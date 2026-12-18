package com.frontline.tickets.dto;

public record ClaimResult(ClaimResponse claim, boolean isNewlyIssued) {
}
