package com.frontline.tickets.model;

import java.time.Instant;

public class Claim {
    private final Long id;
    private final String idempotencyKey;
    private final String requestFingerprint;
    private final Long eventId;
    private final Long ticketTypeId;
    private final String buyerName;
    private final String buyerEmail;
    private final ClaimOutcome outcome;
    private final Instant createdAt;
    private final Instant cancelledAt;

    public Claim(Long id, String idempotencyKey, String requestFingerprint, Long eventId,
                 Long ticketTypeId, String buyerName, String buyerEmail, ClaimOutcome outcome,
                 Instant createdAt, Instant cancelledAt) {
        this.id = id;
        this.idempotencyKey = idempotencyKey;
        this.requestFingerprint = requestFingerprint;
        this.eventId = eventId;
        this.ticketTypeId = ticketTypeId;
        this.buyerName = buyerName;
        this.buyerEmail = buyerEmail;
        this.outcome = outcome;
        this.createdAt = createdAt;
        this.cancelledAt = cancelledAt;
    }

    public Long getId() { return id; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getRequestFingerprint() { return requestFingerprint; }
    public Long getEventId() { return eventId; }
    public Long getTicketTypeId() { return ticketTypeId; }
    public String getBuyerName() { return buyerName; }
    public String getBuyerEmail() { return buyerEmail; }
    public ClaimOutcome getOutcome() { return outcome; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getCancelledAt() { return cancelledAt; }

    public Claim withId(Long newId) {
        return new Claim(newId, idempotencyKey, requestFingerprint, eventId, ticketTypeId,
                buyerName, buyerEmail, outcome, createdAt, cancelledAt);
    }

    public Claim cancel(Instant cancellationTime) {
        return new Claim(id, idempotencyKey, requestFingerprint, eventId, ticketTypeId, buyerName,
                buyerEmail, ClaimOutcome.CANCELLED, createdAt, cancellationTime);
    }
}
