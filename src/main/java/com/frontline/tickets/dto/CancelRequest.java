package com.frontline.tickets.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CancelRequest(
        @NotBlank @Email @Size(max = ClaimRequest.MAX_EMAIL_LENGTH) String buyerEmail) {
}
