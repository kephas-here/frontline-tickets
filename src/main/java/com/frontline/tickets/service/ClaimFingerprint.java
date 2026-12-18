package com.frontline.tickets.service;

import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * Fingerprints a claim request so a reused Idempotency-Key with a different request can be
 * noticed. It is a keyed hash, so the stored value cannot be guessed back into a buyer's name
 * and email. The key is random per start, which fits: the claims live only in memory too.
 */
@Component
final class ClaimFingerprint {

    private static final String ALGORITHM = "HmacSHA256";
    private static final int SECRET_BYTES = 32;

    private final SecretKeySpec secretKey;

    ClaimFingerprint() {
        byte[] secret = new byte[SECRET_BYTES];
        new SecureRandom().nextBytes(secret);
        this.secretKey = new SecretKeySpec(secret, ALGORITHM);
    }

    String of(Long ticketTypeId, String buyerName, String buyerEmail) {
        String content = ticketTypeId + ":" + lengthPrefixed(buyerName)
                + lengthPrefixed(buyerEmail);
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(secretKey);
            return HexFormat.of().formatHex(mac.doFinal(content.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ALGORITHM + " is not available", ex);
        }
    }

    // The length prefix stops a name or email that contains the separator from matching a
    // different request, for example name "A;B" with email "c" against name "A" with email "B;c".
    private static String lengthPrefixed(String text) {
        return text.length() + ":" + text + ";";
    }
}
