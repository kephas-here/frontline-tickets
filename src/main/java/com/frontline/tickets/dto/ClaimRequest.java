package com.frontline.tickets.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ClaimRequest(
        @NotBlank @Size(max = ClaimRequest.MAX_NAME_LENGTH) String buyerName,
        @NotBlank @Email @Size(max = ClaimRequest.MAX_EMAIL_LENGTH) String buyerEmail) {

    public static final int MAX_NAME_LENGTH = 100;
    // 254 is the longest email address allowed by the email standard (RFC 5321).
    public static final int MAX_EMAIL_LENGTH = 254;
}
