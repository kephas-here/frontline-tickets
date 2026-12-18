package com.frontline.tickets.service;

import com.frontline.tickets.dto.ClaimRequest;
import com.frontline.tickets.dto.ClaimResponse;
import com.frontline.tickets.dto.ClaimResult;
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
     * Claims one ticket of a ticket type, safely even if the same request arrives more than once.
     *
     * <p>Order of steps:
     * <ol>
     *   <li>Look the idempotency key up without any lock. A finished request is answered straight away, so a
     *       retry never queues behind other buyers. The same key with different content is a conflict.</li>
     *   <li>Resolve the event and the ticket type (404 if missing or not matching).</li>
     *   <li>Take the lock of this ticket type only, so other ticket types are never blocked.</li>
     *   <li>Inside the lock, look the key up again, because an identical request may have just finished. Then
     *       count the issued claims and store either an ISSUED or a SOLD_OUT record under the key.</li>
     *   <li>Release the lock and return the result.</li>
     * </ol>
     * The lock makes "count, then insert" one step, so two buyers can never both take the last ticket. The
     * repository's putIfAbsent protects the key itself.
     */
    public ClaimResult claimTicket(Long eventId, Long ticketTypeId, String idempotencyKey, ClaimRequest request) {
        requireValidIdempotencyKey(idempotencyKey);
        String buyerName = request.buyerName().trim();
        String buyerEmail = request.buyerEmail().trim().toLowerCase(Locale.ROOT);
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
        return claims.findById(claimId)
                .filter(claim -> claim.getTicketTypeId().equals(ticketTypeId))
                .filter(claim -> claim.getOutcome() == ClaimOutcome.ISSUED)
                .map(ClaimService::toResponse)
                .orElseThrow(() -> new NotFoundException("Claim " + claimId + " not found"));
    }

    private ClaimResult recordNewAttempt(TicketType ticketType, String idempotencyKey, String fingerprint,
                                         String buyerName, String buyerEmail) {
        ClaimOutcome outcome = hasCapacityRemaining(ticketType) ? ClaimOutcome.ISSUED : ClaimOutcome.SOLD_OUT;
        Claim attempt = new Claim(claims.nextId(), idempotencyKey, fingerprint, ticketType.getEventId(),
                ticketType.getId(), buyerName, buyerEmail, outcome, Instant.now(clock));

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
        return new ClaimResult(toResponse(claim), isNewlyIssued);
    }

    private boolean hasCapacityRemaining(TicketType ticketType) {
        long issuedCount = claims.countByTicketTypeIdAndOutcome(ticketType.getId(), ClaimOutcome.ISSUED);
        return issuedCount < ticketType.getCapacity();
    }

    // The event is checked too, because deleting an event leaves its ticket types behind.
    private TicketType findTicketType(Long eventId, Long ticketTypeId) {
        if (!events.existsById(eventId)) {
            throw new NotFoundException("Event " + eventId + " not found");
        }
        return ticketTypes.findById(ticketTypeId)
                .filter(ticketType -> ticketType.getEventId().equals(eventId))
                .orElseThrow(() -> new NotFoundException(
                        "Ticket type " + ticketTypeId + " not found for event " + eventId));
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
                claim.getBuyerEmail(), claim.getCreatedAt());
    }
}
