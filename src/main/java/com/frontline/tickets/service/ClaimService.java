package com.frontline.tickets.service;

import com.frontline.tickets.dto.ClaimRequest;
import com.frontline.tickets.dto.ClaimResponse;
import com.frontline.tickets.dto.ClaimResult;
import com.frontline.tickets.exception.ClaimCancelledException;
import com.frontline.tickets.exception.ClaimNotCancellableException;
import com.frontline.tickets.exception.IdempotencyConflictException;
import com.frontline.tickets.exception.InvalidIdempotencyKeyException;
import com.frontline.tickets.exception.NotFoundException;
import com.frontline.tickets.exception.SoldOutException;
import com.frontline.tickets.model.Claim;
import com.frontline.tickets.model.ClaimOutcome;
import com.frontline.tickets.model.TicketType;
import com.frontline.tickets.repository.ClaimRepository;
import com.frontline.tickets.repository.EventRepository;
import com.frontline.tickets.repository.TicketTypeRepository;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class ClaimService {

    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 255;
    private static final String FINGERPRINT_SEPARATOR = "|";

    private final ClaimRepository claims;
    private final TicketTypeRepository ticketTypes;
    private final EventRepository events;
    private final Clock clock;
    private final Map<Long, Object> locksByTicketTypeId = new ConcurrentHashMap<>();

    public ClaimService(ClaimRepository claims, TicketTypeRepository ticketTypes, EventRepository events,
                        Clock clock) {
        this.claims = claims;
        this.ticketTypes = ticketTypes;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Order: check the key without a lock, resolve event and ticket type, take the ticket type's lock,
     * check the key again, then count and save. The lock makes "count, then save" one step, so the last
     * ticket cannot be sold twice.
     */
    public ClaimResult claimTicket(Long eventId, Long ticketTypeId, String idempotencyKey, ClaimRequest request) {
        requireValidIdempotencyKey(idempotencyKey);
        String buyerName = request.buyerName().trim();
        String buyerEmail = normaliseEmail(request.buyerEmail());
        String fingerprint = fingerprint(ticketTypeId, buyerName, buyerEmail);

        Optional<Claim> earlierAttempt = claims.findByIdempotencyKey(idempotencyKey);
        if (earlierAttempt.isPresent()) {
            return replay(earlierAttempt.get(), fingerprint);
        }

        TicketType ticketType = findTicketType(eventId, ticketTypeId);
        synchronized (lockFor(ticketTypeId)) {
            Optional<Claim> justFinishedAttempt = claims.findByIdempotencyKey(idempotencyKey);
            if (justFinishedAttempt.isPresent()) {
                return replay(justFinishedAttempt.get(), fingerprint);
            }
            return recordNewAttempt(ticketType, idempotencyKey, fingerprint, buyerName, buyerEmail);
        }
    }

    public ClaimResponse get(Long eventId, Long ticketTypeId, Long claimId) {
        findTicketType(eventId, ticketTypeId);
        return toResponse(findClaim(ticketTypeId, claimId));
    }

    public List<ClaimResponse> list(Long eventId, Long ticketTypeId, ClaimOutcome outcome, String buyerEmail) {
        findTicketType(eventId, ticketTypeId);
        return claims.findByTicketTypeId(ticketTypeId).stream()
                .filter(claim -> outcome == null || claim.getOutcome() == outcome)
                .filter(claim -> buyerEmail == null || claim.getBuyerEmail().equals(normaliseEmail(buyerEmail)))
                .map(ClaimService::toResponse)
                .toList();
    }

    /** Takes the same lock as claiming, so a claim that is counting tickets never sees a half-done cancel. */
    public ClaimResponse cancel(Long eventId, Long ticketTypeId, Long claimId) {
        findTicketType(eventId, ticketTypeId);
        synchronized (lockFor(ticketTypeId)) {
            return toResponse(cancelIfIssued(findClaim(ticketTypeId, claimId)));
        }
    }

    private Claim cancelIfIssued(Claim claim) {
        return switch (claim.getOutcome()) {
            case ISSUED -> claims.replace(claim.cancel(Instant.now(clock)));
            case CANCELLED -> claim;
            case SOLD_OUT -> throw new ClaimNotCancellableException(
                    "Claim " + claim.getId() + " was a sold-out refusal, so there is no ticket to cancel");
        };
    }

    private Claim findClaim(Long ticketTypeId, Long claimId) {
        return claims.findById(claimId)
                .filter(claim -> claim.getTicketTypeId().equals(ticketTypeId))
                .orElseThrow(() -> new NotFoundException("Claim " + claimId + " not found"));
    }

    private ClaimResult recordNewAttempt(TicketType ticketType, String idempotencyKey, String fingerprint,
                                         String buyerName, String buyerEmail) {
        ClaimOutcome outcome = hasCapacityRemaining(ticketType) ? ClaimOutcome.ISSUED : ClaimOutcome.SOLD_OUT;
        Claim attempt = new Claim(claims.nextId(), idempotencyKey, fingerprint, ticketType.getEventId(),
                ticketType.getId(), buyerName, buyerEmail, outcome, Instant.now(clock), null);

        Optional<Claim> claimHoldingKey = claims.putIfAbsent(attempt);
        if (claimHoldingKey.isPresent()) {
            return replay(claimHoldingKey.get(), fingerprint);
        }
        return toResult(attempt, true);
    }

    private ClaimResult replay(Claim earlierClaim, String fingerprint) {
        if (!earlierClaim.getRequestFingerprint().equals(fingerprint)) {
            throw new IdempotencyConflictException("This Idempotency-Key was already used with a different request");
        }
        return toResult(earlierClaim, false);
    }

    private ClaimResult toResult(Claim claim, boolean isNewlyIssued) {
        if (claim.getOutcome() == ClaimOutcome.SOLD_OUT) {
            throw new SoldOutException("Ticket type " + claim.getTicketTypeId() + " is sold out");
        }
        if (claim.getOutcome() == ClaimOutcome.CANCELLED) {
            throw new ClaimCancelledException(
                    "Claim " + claim.getId() + " was cancelled, use a new Idempotency-Key to claim again");
        }
        return new ClaimResult(toResponse(claim), isNewlyIssued);
    }

    private boolean hasCapacityRemaining(TicketType ticketType) {
        long issuedCount = claims.countByTicketTypeIdAndOutcome(ticketType.getId(), ClaimOutcome.ISSUED);
        return issuedCount < ticketType.getCapacity();
    }

    private TicketType findTicketType(Long eventId, Long ticketTypeId) {
        if (!events.existsById(eventId)) {
            throw new NotFoundException("Event " + eventId + " not found");
        }
        return ticketTypes.findById(ticketTypeId)
                .filter(ticketType -> ticketType.getEventId().equals(eventId))
                .orElseThrow(() -> new NotFoundException(
                        "Ticket type " + ticketTypeId + " not found for event " + eventId));
    }

    private static String normaliseEmail(String buyerEmail) {
        return buyerEmail.toLowerCase(Locale.ROOT);
    }

    private Object lockFor(Long ticketTypeId) {
        return locksByTicketTypeId.computeIfAbsent(ticketTypeId, id -> new Object());
    }

    private void requireValidIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey.isBlank()) {
            throw new InvalidIdempotencyKeyException("Idempotency-Key must not be blank");
        }
        if (idempotencyKey.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new InvalidIdempotencyKeyException(
                    "Idempotency-Key must be at most " + MAX_IDEMPOTENCY_KEY_LENGTH + " characters");
        }
    }

    private static String fingerprint(Long ticketTypeId, String buyerName, String buyerEmail) {
        String content = ticketTypeId + FINGERPRINT_SEPARATOR + buyerName + FINGERPRINT_SEPARATOR + buyerEmail;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    static ClaimResponse toResponse(Claim claim) {
        return new ClaimResponse(claim.getId(), claim.getEventId(), claim.getTicketTypeId(), claim.getBuyerName(),
                claim.getBuyerEmail(), claim.getOutcome(), claim.getCreatedAt(), claim.getCancelledAt());
    }
}
