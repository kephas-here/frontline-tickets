package com.frontline.tickets.service;

import com.frontline.tickets.dto.ClaimResponse;

/**
 * What the claim service hands back to the controller. The controller needs {@code isNewlyIssued} to choose
 * between 201 (new ticket) and 200 (replay of an earlier request).
 */
public record ClaimResult(ClaimResponse claim, boolean isNewlyIssued) {
}
