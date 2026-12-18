package com.frontline.tickets.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ClaimFingerprintTest {

    @Test
    void shouldGiveTheSameFingerprintForTheSameRequest() {
        assertThat(ClaimFingerprint.of(3L, "Ama Mensah", "ama@example.com"))
                .isEqualTo(ClaimFingerprint.of(3L, "Ama Mensah", "ama@example.com"));
    }

    @Test
    void shouldGiveADifferentFingerprintForADifferentTicketType() {
        assertThat(ClaimFingerprint.of(3L, "Ama Mensah", "ama@example.com"))
                .isNotEqualTo(ClaimFingerprint.of(4L, "Ama Mensah", "ama@example.com"));
    }

    @Test
    void shouldNotMixUpTextThatMovesACharacterAcrossTheNameAndEmailBoundary() {
        assertThat(ClaimFingerprint.of(3L, "A;B", "c"))
                .isNotEqualTo(ClaimFingerprint.of(3L, "A", "B;c"));
    }
}
