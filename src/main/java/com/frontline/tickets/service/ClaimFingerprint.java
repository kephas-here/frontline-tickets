package com.frontline.tickets.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

final class ClaimFingerprint {

    private ClaimFingerprint() { }

    static String of(Long ticketTypeId, String buyerName, String buyerEmail) {
        String content = ticketTypeId + ":" + lengthPrefixed(buyerName)
                + lengthPrefixed(buyerEmail);
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    // The length prefix stops a name or email that contains the separator from matching a
    // different request, for example name "A;B" with email "c" against name "A" with email "B;c".
    private static String lengthPrefixed(String text) {
        return text.length() + ":" + text + ";";
    }
}
