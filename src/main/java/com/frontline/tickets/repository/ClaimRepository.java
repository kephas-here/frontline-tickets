package com.frontline.tickets.repository;

import com.frontline.tickets.model.Claim;
import com.frontline.tickets.model.ClaimOutcome;
import org.springframework.stereotype.Repository;

import java.util.Comparator;
import java.util.List;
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

    public List<Claim> findByTicketTypeId(Long ticketTypeId) {
        return claimsById.values().stream()
                .filter(claim -> claim.getTicketTypeId().equals(ticketTypeId))
                .sorted(Comparator.comparing(Claim::getId))
                .toList();
    }

    public Claim replace(Claim claim) {
        claimsById.put(claim.getId(), claim);
        claimsByIdempotencyKey.put(claim.getIdempotencyKey(), claim);
        return claim;
    }

    public long countByTicketTypeIdAndOutcome(Long ticketTypeId, ClaimOutcome outcome) {
        return claimsById.values().stream()
                .filter(claim -> claim.getTicketTypeId().equals(ticketTypeId)
                        && claim.getOutcome() == outcome)
                .count();
    }

    // Returns the claim already holding the key, or empty if this claim was stored.
    public Optional<Claim> putIfAbsent(Claim claim) {
        Claim existingClaim = claimsByIdempotencyKey.putIfAbsent(claim.getIdempotencyKey(), claim);
        if (existingClaim != null) {
            return Optional.of(existingClaim);
        }
        claimsById.put(claim.getId(), claim);
        return Optional.empty();
    }
}
