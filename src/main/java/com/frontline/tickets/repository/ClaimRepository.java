package com.frontline.tickets.repository;

import com.frontline.tickets.model.Claim;
import com.frontline.tickets.model.ClaimOutcome;
import org.springframework.stereotype.Repository;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Repository
public class ClaimRepository {

    private final Map<Long, Claim> claimsById = new ConcurrentHashMap<>();
    private final Map<String, Claim> claimsByIdempotencyKey = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong();

    public long nextId() { return sequence.incrementAndGet(); }

    public Optional<Claim> findById(Long id) { return Optional.ofNullable(claimsById.get(id)); }

    public Optional<Claim> findByIdempotencyKey(String idempotencyKey) {
        return Optional.ofNullable(claimsByIdempotencyKey.get(idempotencyKey));
    }

    public long countByTicketTypeIdAndOutcome(Long ticketTypeId, ClaimOutcome outcome) {
        return claimsById.values().stream()
                .filter(claim -> claim.getTicketTypeId().equals(ticketTypeId) && claim.getOutcome() == outcome)
                .count();
    }

    /**
     * Stores the claim only if no claim holds its idempotency key yet. The check and the insert are one atomic
     * step, so two requests with the same key can never both be stored.
     *
     * @return the claim that already holds the key, or empty if the given claim was stored
     */
    public Optional<Claim> putIfAbsent(Claim claim) {
        Claim existingClaim = claimsByIdempotencyKey.putIfAbsent(claim.getIdempotencyKey(), claim);
        if (existingClaim != null) {
            return Optional.of(existingClaim);
        }
        claimsById.put(claim.getId(), claim);
        return Optional.empty();
    }
}
