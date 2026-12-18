package com.frontline.tickets.repository;

import com.frontline.tickets.model.Claim;
import com.frontline.tickets.model.ClaimOutcome;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ClaimRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-01-01T10:00:00Z");

    private final ClaimRepository repository = new ClaimRepository();

    @Test
    void shouldGiveEachStoredClaimTheNextId() {
        Claim first = repository.saveIfKeyAbsent(draft("key-1", 1L, ClaimOutcome.ISSUED)).claim();
        Claim second = repository.saveIfKeyAbsent(draft("key-2", 1L, ClaimOutcome.ISSUED)).claim();

        assertThat(first.getId()).isEqualTo(1L);
        assertThat(second.getId()).isEqualTo(2L);
    }

    @Test
    void shouldReturnTheClaimHoldingTheKeyInsteadOfStoringASecondOne() {
        Claim first = repository.saveIfKeyAbsent(draft("key-1", 1L, ClaimOutcome.ISSUED)).claim();

        ClaimRepository.SaveResult second =
                repository.saveIfKeyAbsent(draft("key-1", 2L, ClaimOutcome.ISSUED));

        assertThat(second.wasStored()).isFalse();
        assertThat(second.claim().getId()).isEqualTo(first.getId());
        assertThat(repository.findByTicketTypeId(2L)).isEmpty();
    }

    @Test
    void shouldFindAStoredClaimByIdAndByKey() {
        Claim stored = repository.saveIfKeyAbsent(draft("key-1", 1L, ClaimOutcome.ISSUED)).claim();

        assertThat(repository.findById(stored.getId())).contains(stored);
        assertThat(repository.findByIdempotencyKey("key-1")).contains(stored);
        assertThat(repository.findByIdempotencyKey("other-key")).isEmpty();
    }

    @Test
    void shouldListOnlyTheClaimsOfOneTicketTypeOldestFirst() {
        repository.saveIfKeyAbsent(draft("key-1", 1L, ClaimOutcome.ISSUED));
        repository.saveIfKeyAbsent(draft("key-2", 2L, ClaimOutcome.ISSUED));
        repository.saveIfKeyAbsent(draft("key-3", 1L, ClaimOutcome.SOLD_OUT));

        assertThat(repository.findByTicketTypeId(1L))
                .extracting(Claim::getIdempotencyKey)
                .containsExactly("key-1", "key-3");
    }

    @Test
    void shouldCountOnlyIssuedClaims() {
        repository.saveIfKeyAbsent(draft("key-1", 1L, ClaimOutcome.ISSUED));
        repository.saveIfKeyAbsent(draft("key-2", 1L, ClaimOutcome.SOLD_OUT));
        repository.saveIfKeyAbsent(draft("key-3", 2L, ClaimOutcome.ISSUED));

        assertThat(repository.countIssued(1L)).isEqualTo(1);
        assertThat(repository.countIssued(3L)).isZero();
    }

    @Test
    void shouldStopCountingAClaimOnceItIsCancelled() {
        Claim stored = repository.saveIfKeyAbsent(draft("key-1", 1L, ClaimOutcome.ISSUED)).claim();

        repository.replace(stored.cancel(NOW));

        assertThat(repository.countIssued(1L)).isZero();
        assertThat(repository.findByIdempotencyKey("key-1").orElseThrow().getOutcome())
                .isEqualTo(ClaimOutcome.CANCELLED);
    }

    private static Claim draft(String idempotencyKey, long ticketTypeId, ClaimOutcome outcome) {
        return new Claim(null, idempotencyKey, "fingerprint", 1L, ticketTypeId, "Ama Mensah",
                "ama@example.com", outcome, NOW, null);
    }
}
