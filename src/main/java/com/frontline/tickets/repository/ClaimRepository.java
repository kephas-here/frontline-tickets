package com.frontline.tickets.repository;

import com.frontline.tickets.model.Claim;
import com.frontline.tickets.model.ClaimOutcome;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The claims live in one map by id. The key index and the ticket type index only hold ids, so
 * there is never a second copy of a claim that could go stale. Writes are synchronized and
 * add to the claim map first, so a lookup that finds an id always finds its claim.
 */
@Repository
public class ClaimRepository {

    public record SaveResult(Claim claim, boolean wasStored) { }

    private final Map<Long, Claim> claimsById = new ConcurrentHashMap<>();
    private final Map<String, Long> claimIdsByIdempotencyKey = new ConcurrentHashMap<>();
    private final Map<Long, Set<Long>> claimIdsByTicketTypeId = new ConcurrentHashMap<>();
    private final Map<Long, AtomicInteger> issuedCountsByTicketTypeId = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong();

    public Optional<Claim> findById(Long id) { return Optional.ofNullable(claimsById.get(id)); }

    public Optional<Claim> findByIdempotencyKey(String idempotencyKey) {
        return Optional.ofNullable(claimIdsByIdempotencyKey.get(idempotencyKey))
                .map(claimsById::get);
    }

    /** The claims of one ticket type, oldest first. */
    public List<Claim> findByTicketTypeId(Long ticketTypeId) {
        return claimIdsByTicketTypeId.getOrDefault(ticketTypeId, Set.of()).stream()
                .map(claimsById::get)
                .toList();
    }

    public int countIssued(Long ticketTypeId) {
        AtomicInteger issuedCount = issuedCountsByTicketTypeId.get(ticketTypeId);
        return issuedCount == null ? 0 : issuedCount.get();
    }

    /**
     * Gives the draft its id and stores it, unless its key is taken. Either way the result
     * holds the claim that owns the key, and says whether the draft was the one stored.
     */
    public synchronized SaveResult saveIfKeyAbsent(Claim draft) {
        Long existingId = claimIdsByIdempotencyKey.get(draft.getIdempotencyKey());
        if (existingId != null) {
            return new SaveResult(claimsById.get(existingId), false);
        }
        Claim claim = draft.withId(sequence.incrementAndGet());
        claimsById.put(claim.getId(), claim);
        claimIdsByTicketTypeId
                .computeIfAbsent(claim.getTicketTypeId(), id -> new ConcurrentSkipListSet<>())
                .add(claim.getId());
        countIssuedChange(claim, 1);
        claimIdsByIdempotencyKey.put(claim.getIdempotencyKey(), claim.getId());
        return new SaveResult(claim, true);
    }

    public synchronized Claim replace(Claim claim) {
        Claim previous = claimsById.put(claim.getId(), claim);
        if (previous != null) {
            countIssuedChange(previous, -1);
        }
        countIssuedChange(claim, 1);
        return claim;
    }

    private void countIssuedChange(Claim claim, int change) {
        if (claim.getOutcome() == ClaimOutcome.ISSUED) {
            issuedCountsByTicketTypeId
                    .computeIfAbsent(claim.getTicketTypeId(), id -> new AtomicInteger())
                    .addAndGet(change);
        }
    }
}
