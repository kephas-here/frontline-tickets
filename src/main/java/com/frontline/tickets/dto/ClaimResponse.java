package com.frontline.tickets.dto;

import java.time.Instant;

public record ClaimResponse(Long id, Long eventId, Long ticketTypeId, String buyerName, String buyerEmail,
                            Instant createdAt) {
}
