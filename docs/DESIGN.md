# Design: claiming a ticket

## The business problem

Frontline Tickets sells tickets for events, and the website already lists events and the ticket types on sale. What the business needs now is a way for a buyer to claim a ticket. They need three things from it:

- Nobody gets a ticket when the ticket type is sold out.
- If the buyer's phone drops the connection and the app retries, they must not end up with two tickets.
- If a buyer disputes a purchase later, the business must be able to see what happened.

I am treating a claim as a purchase. There is no payment in this lab.

## How I modelled it

```
Event 1 ── * TicketType 1 ── * Claim
```

I decided a claim belongs to a **ticket type**, not to the event. The reason is that capacity and price already live on the ticket type. Standard and VIP are just two ticket types on the same event, each with its own capacity. So when the business adds tiers later, I do not need to rewrite anything. They are just more ticket types.

Each claim stores: `id`, `idempotencyKey`, `requestFingerprint`, `eventId`, `ticketTypeId`, `buyerName`, `buyerEmail`, `outcome` (`ISSUED`, `SOLD_OUT` or `CANCELLED`), `createdAt` and `cancelledAt`.

I decided to store the sold-out refusals too, not only the successes. The business needs a full history to settle disputes, and a refusal is part of that history. Only `ISSUED` claims count against capacity.

## Endpoints

| Verb and URI | What it does | Success |
|---|---|---|
| `POST /api/events/{eventId}/ticket-types/{ticketTypeId}/claims` | Claim one ticket. Needs header `Idempotency-Key` (1 to 255 characters). Body: `{buyerName, buyerEmail}` | `201` with `Location`, or `200` on a replay |
| `GET /api/events/{eventId}/ticket-types/{ticketTypeId}/claims/{claimId}` | Fetch one claim, whatever its outcome. It is what `Location` points at | `200` |
| `GET /api/events/{eventId}/ticket-types/{ticketTypeId}/claims` | List the claim history of a ticket type. Optional filters `outcome` and `buyerEmail` (see the improvement section) | `200` |
| `POST /api/events/{eventId}/ticket-types/{ticketTypeId}/claims/{claimId}/cancel` | Cancel an issued claim and give the ticket back (see the improvement section) | `200` |

I made `Idempotency-Key` required on this POST only. The other POST endpoints stay as they are.

### Request

```http
POST /api/events/1/ticket-types/2/claims
Idempotency-Key: 7c9e6679-7425-40de-944b-e07fc1f90ae7
Content-Type: application/json

{
  "buyerName": "Ama Mensah",
  "buyerEmail": "ama@example.com"
}
```

There is no amount in the body. The price comes from the ticket type, so the client cannot choose it, and there is no payment in this lab. Which ticket type is being claimed comes from the URL.

| Field | Rule |
|---|---|
| `Idempotency-Key` (header) | Required, 1 to 255 characters. The client makes a new one per purchase attempt, for example a UUID, and reuses it only when retrying |
| `buyerName` | Required, not blank, at most 100 characters |
| `buyerEmail` | Required, not blank, valid email, at most 254 characters (the longest valid address) |

### Response (201 or 200)

```json
{
  "id": 1,
  "eventId": 1,
  "ticketTypeId": 2,
  "buyerName": "Ama Mensah",
  "buyerEmail": "ama@example.com",
  "outcome": "ISSUED",
  "createdAt": "2026-12-18T15:30:00Z",
  "cancelledAt": null
}
```

A sold-out refusal and the other errors use the existing `ApiError` shape instead:

```json
{
  "timestamp": "2026-12-18T15:30:00Z",
  "status": 409,
  "error": "Conflict",
  "message": "Ticket type 2 is sold out",
  "fields": {}
}
```

## Status codes

| Situation | Status |
|---|---|
| First successful claim | 201, with `Location` and the claim in the body |
| Same key and same request again | 200, the original claim, no new ticket |
| Same key but different request content | 409, the key was already used with a different request |
| Ticket type is sold out | 409, sold out (recorded in history) |
| Same key replayed after a sold-out refusal | 409, sold out again |
| Same key replayed after the claim was cancelled | 409, the claim was cancelled |
| Cancel an issued claim, or one already cancelled | 200, the claim |
| Cancel a sold-out refusal | 409 |
| List the claims of a ticket type | 200, possibly an empty list |
| Unknown event, unknown ticket type, ticket type under another event, or event deleted but its ticket type still there | 404 |
| Invalid body (blank name, bad email) | 400, with per-field detail in `fields` |
| Missing, blank or too long `Idempotency-Key` | 400 |
| GET, list or cancel of an unknown claim, event or ticket type, or ids that do not match | 404 |
| Unknown `outcome` filter on the list | 400 |

Errors keep the existing `ApiError` shape. I chose 200 for a replay because nothing new was created, and 409 for conflicts because the request clashes with what the server already holds.

## What happens when the same request is sent twice

The `Idempotency-Key` identifies one purchase attempt. I store it on the claim, together with a SHA-256 fingerprint of the ticket type id, the buyer name and the buyer email, after normalising (see the last section). Each text is written with its length in front of it, for example `3:9:Ama Mensah;15:ama@example.com;`, so a name or email that contains a separator character can never look like a different request.

I decided the key is what says "this is a retry". The fingerprint is only a safety check that the retry has the same content. I could not use the fingerprint alone, because two different buyers can send identical bodies and both deserve a ticket.

The steps in the service are:

1. Look up the key without any lock. If it exists with the same fingerprint, return the stored result. If the fingerprint is different, return 409.
2. Find the event and the ticket type. Return 404 if either is missing or they do not belong together.
3. Take the lock for that ticket type.
4. Inside the lock, look up the key again, because an identical request may have just finished. Then count the `ISSUED` claims. If the ticket type is full, save a `SOLD_OUT` record and return 409. Otherwise save an `ISSUED` claim.
5. Release the lock.

The first lookup is outside the lock on purpose. A retry of a claim that already finished should not queue behind other buyers.

### Trace: a retry after a lost response

Ticket type 3 ("Conference pass", capacity 5), no claims yet.

| Step | Request | Result | Claim store afterwards |
|---|---|---|---|
| 1 | `POST …/3/claims`, key `K1`, Ama / ama@x.com | `201`, claim 1. The response is lost on the way back | `[#1 K1 ISSUED Ama]` |
| 2 | Client retries with key `K1` and the same body | Key found, fingerprint matches, so `200` with claim 1 | unchanged |
| 3 | Key `K1` again, but the body now says Kofi | Key found, fingerprint differs, so `409` | unchanged |

After the retry there is still exactly one claim, one ticket issued and four left.

## Improvement: claim history and cancelling a claim

### Why

Two business needs were still open. When a buyer disputes a purchase, support can see nothing, because the history is stored but there is no way to read it. And when a buyer cannot attend, there is no way to give the ticket back, so it stays lost for the event. I decided to add both, and they belong together: a cancelled claim must stay in the history, and cancelling must free the ticket.

### New endpoints

| Verb and URI | What it does | Success |
|---|---|---|
| `GET /api/events/{eventId}/ticket-types/{ticketTypeId}/claims` | List the claims of a ticket type, oldest first. Optional filters: `outcome` (`ISSUED`, `SOLD_OUT`, `CANCELLED`) and `buyerEmail` | `200` |
| `POST /api/events/{eventId}/ticket-types/{ticketTypeId}/claims/{claimId}/cancel` | Cancel an issued claim and give the ticket back. No body | `200` with the claim |

I used `POST .../cancel` and not `DELETE`, because nothing is deleted. The claim stays in the history with a new outcome.

### What changes in the model

- `ClaimOutcome` gets a third value, `CANCELLED`. Capacity still counts only `ISSUED` claims, so cancelling a claim frees its ticket with no change to the capacity rule. This is the same reason tiers need no rewrite.
- A claim gets a `cancelledAt` time (empty until cancelled), so a dispute shows when it was cancelled.
- `ClaimResponse` gets two new fields, `outcome` and `cancelledAt`. The old fields are unchanged, and the new ones are only added.
- `GET .../claims/{claimId}` now returns any recorded claim, whether issued, cancelled or a sold-out refusal, because it is now the way to look at the history. It used to return only issued claims.

### Rules for cancelling

| Situation | Result |
|---|---|
| Claim is `ISSUED` | It becomes `CANCELLED`, `cancelledAt` is set, `200` with the claim |
| Claim is already `CANCELLED` | `200` with the claim, nothing changes. Cancelling twice is safe, like a retry |
| Claim is a `SOLD_OUT` refusal | `409`, because it was never a ticket |
| Unknown event, ticket type or claim, or ids that do not match | `404` |

Cancelling takes the same per-ticket-type lock as claiming. Without it, a claim counting the tickets could race with a cancel and see the wrong number.

### Retry of a cancelled claim

If a buyer's key belongs to a claim that was later cancelled, sending that key again returns `409` ("this claim was cancelled, use a new Idempotency-Key"). It does not issue the ticket again and it does not return the dead ticket as a success. This matches the sold-out rule: the outcome stored under a key is fixed, and a buyer who wants a ticket again uses a new key.

### History list

- The list shows every outcome unless filtered, so it includes the `SOLD_OUT` refusals.
- `buyerEmail` is lower-cased before matching, the same way claims are stored.
- An unknown `outcome` value gives `400`. This comes from Spring's standard handling, so the body is not an `ApiError`. I did not add a global handler for it, because that would also change how the existing endpoints answer a bad path id.
- I did not add paging. For this lab the list is small, and I will say so in the test note.

## Small decisions I made

- **Input is normalised.** Before I build the fingerprint (and before I store the claim) I trim the buyer name and lower-case the email. So `Ama@x.com` and `ama@x.com` count as the same request, and a retry with slightly different typing is still recognised as a retry. I do not trim the email because the email validation already rejects an email with spaces around it. I do not lower-case the name, because it is the buyer's own text.
- **Replays are answered first.** A replay is answered from the stored claim in step 1, before the event is looked up. So a replay still returns 200 even if the event was deleted afterwards. That is correct, because the purchase did happen.
- **Lowered capacity.** If an organiser lowers a ticket type's capacity below what is already issued, I do not revoke those tickets. New claims get 409, because I refuse when issued is greater than or equal to capacity.
