package com.frontline.tickets.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ClaimFingerprintTest {

    private final ClaimFingerprint fingerprints = new ClaimFingerprint();

    @Test
    void shouldGiveTheSameFingerprintForTheSameRequest() {
        assertThat(fingerprints.of(3L, "Ama Mensah", "ama@example.com"))
                .isEqualTo(fingerprints.of(3L, "Ama Mensah", "ama@example.com"));
    }

    @Test
    void shouldGiveADifferentFingerprintForADifferentTicketType() {
        assertThat(fingerprints.of(3L, "Ama Mensah", "ama@example.com"))
                .isNotEqualTo(fingerprints.of(4L, "Ama Mensah", "ama@example.com"));
    }

    @Test
    void shouldNotMixUpTextThatMovesACharacterAcrossTheNameAndEmailBoundary() {
        assertThat(fingerprints.of(3L, "A;B", "c"))
                .isNotEqualTo(fingerprints.of(3L, "A", "B;c"));
    }

    @Test
    void shouldNotMixUpDigitsMovedBetweenTheTicketTypeIdAndTheName() {
        assertThat(fingerprints.of(1L, "1", "a"))
                .isNotEqualTo(fingerprints.of(11L, "", "a"));
    }

    @Test
    void shouldNotShowTheBuyerDetailsInTheFingerprint() {
        assertThat(fingerprints.of(3L, "Ama Mensah", "ama@example.com"))
                .matches("[0-9a-f]{64}")
                .doesNotContain("ama");
    }

    @Test
    void shouldUseADifferentSecretKeyForEachStart() {
        assertThat(new ClaimFingerprint().of(3L, "Ama Mensah", "ama@example.com"))
                .isNotEqualTo(new ClaimFingerprint().of(3L, "Ama Mensah", "ama@example.com"));
    }
}
