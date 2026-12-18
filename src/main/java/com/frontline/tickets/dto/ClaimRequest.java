package com.frontline.tickets.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record ClaimRequest(@NotBlank String buyerName, @NotBlank @Email String buyerEmail) {
}
