package com.frontline.tickets.dto;

import com.frontline.tickets.model.ClaimOutcome;

import java.time.Instant;

public record ClaimResponse(Long id, Long eventId, Long ticketTypeId, String buyerName,
                            String buyerEmail, ClaimOutcome outcome, Instant createdAt,
                            Instant cancelledAt) {
}
