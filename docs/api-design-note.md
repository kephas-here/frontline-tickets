# API design note: claiming a ticket

## Resource model

```
Event 1 ── * TicketType 1 ── * Claim
```

A **claim** is one purchase attempt for one ticket of one ticket type. It points at a ticket type, never directly at the event, because capacity and price belong to the ticket type. Standard and VIP are simply two ticket types of the same event, so adding tiers later needs no new code.

A claim is stored with: `id`, `idempotencyKey`, `requestFingerprint`, `eventId`, `ticketTypeId`, `buyerName`, `buyerEmail`, `outcome` (`ISSUED` or `SOLD_OUT`) and `createdAt`. Both outcomes are kept, so a disputed purchase can be reconstructed. Only `ISSUED` claims use up capacity.

## URIs, verbs, status codes

| Verb and URI | Purpose | Success |
|---|---|---|
| `POST /api/events/{eventId}/ticket-types/{ticketTypeId}/claims` | Claim one ticket. Requires header `Idempotency-Key` (1 to 255 characters). Body: `{buyerName, buyerEmail}` | `201` + `Location` on first success, `200` on replay |
| `GET /api/events/{eventId}/ticket-types/{ticketTypeId}/claims/{claimId}` | Fetch one issued claim (the target of `Location`) | `200` |

| Situation | Status |
|---|---|
| First successful claim | 201, `Location`, `ClaimResponse` body |
| Same key, same request, seen again | 200, the original claim, no new ticket |
| Same key, different request content | 409 "key already used with a different request" |
| Ticket type sold out | 409 "sold out" (the refusal is recorded) |
| Same key replayed after a sold-out refusal | 409 sold out again (the outcome of a key is fixed) |
| Unknown event, unknown ticket type, ticket type belonging to another event, event deleted but ticket type left behind | 404 |
| Invalid body (blank name, bad email) | 400 with per-field detail in `fields` |
| Missing, blank or over-long `Idempotency-Key` | 400 |
| GET of an unknown claim, or ids that do not match the claim | 404 |

All errors use the existing `ApiError` shape. `Idempotency-Key` is required on this POST only; other POST endpoints are unchanged.

## When the same request is sent twice

The key identifies one purchase attempt. We store it on the claim, together with a SHA-256 fingerprint of `ticketTypeId|buyerName|buyerEmail`. The key decides whether a request is a retry. The fingerprint only decides whether a retry is *honest* (same content) or a clash (same key, different content). Two different buyers may send identical bodies with different keys, and they must each get a ticket, so the fingerprint is never used on its own.

Service steps: (1) look the key up with no lock; (2) resolve event and ticket type, 404 if missing; (3) take the lock for that ticket type; (4) inside the lock, look the key up again, count `ISSUED` claims, and save either `ISSUED` or `SOLD_OUT` using an atomic "save if key absent"; (5) release the lock.

### Trace: a retry after a lost response

Ticket type 3 ("Conference pass", capacity 5), no claims yet.

| Step | Request | Result | Claim store afterwards |
|---|---|---|---|
| 1 | `POST …/3/claims`, key `K1`, Ama / ama@x.com | `201`, claim id 1, `Location` set. The response is lost on the way back | `[#1 K1 ISSUED Ama]` |
| 2 | Client retries: same key `K1`, same body | Key found, fingerprint matches, so `200` with claim #1. No lock taken | unchanged: `[#1 K1 ISSUED Ama]` |
| 3 | Same key `K1`, body now says Kofi | Key found, fingerprint differs, so `409` | unchanged |

State after the retry: one claim, one ticket issued, four left. A retry never changes the store.

## Decisions to confirm

- The fingerprint joins its parts with `|` and does no trimming or lower-casing. `Ama@x.com` and `ama@x.com` count as different requests.
- A replay is answered from the stored claim in step 1, before the event is looked up, so a replay still returns 200 even if the event was deleted afterwards.
- If an organiser lowers a ticket type's capacity below the number already issued, new claims get 409. Issued tickets are not revoked.
