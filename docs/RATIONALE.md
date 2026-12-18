# Design rationale

This note explains why I built the claim feature the way I did. [DESIGN.md](DESIGN.md) says what the API does. This one says why.

## Why an Idempotency-Key plus a fingerprint

The business problem is a buyer on a weak connection. They press "claim", the ticket is issued, the response is lost, and the app sends the same request again. Without protection the buyer gets two tickets and the business loses one.

So I made the client send an `Idempotency-Key`. One key means one purchase attempt. If the server sees a key it already knows, it returns the stored result and does not issue anything new.

I also store a keyed (HMAC-SHA-256) fingerprint of the ticket type id, buyer name and buyer email with each claim. The fingerprint has one job: to notice when the **same key** arrives with a **different request**. That is a client bug, or a key being reused by mistake, and I answer it with 409 instead of silently returning someone else's ticket.

I do not use the fingerprint to decide whether something is a retry. Two different buyers can send identical bodies, and each must get a ticket. Only the key says "this is a retry".

I store the key on the claim itself, in the same in-memory repository. That way the history and the retry protection are the same data. Nothing can be forgotten while the other is remembered, and there is no cache or expiry to reason about.

## Why the key check happens before the lock

The first thing the service does is look the key up with no lock. If the claim is already finished, the answer is just a read. A retry then never waits behind other buyers who are fighting for the last tickets. The key is checked a second time inside the lock, because an identical request might have finished while this one was waiting.

## Why a lock per ticket type

The dangerous moment is the last ticket. Two buyers both count the claims, both see "4 of 5", and both save. That gives 6 tickets for 5 seats. The count and the save have to happen as one step.

I lock around that step with one lock per ticket type, kept in a `ConcurrentHashMap` and created with `computeIfAbsent`. I did not use one global lock, because then a buyer for a standard ticket would wait for a buyer of a VIP ticket for no reason. Different ticket types never block each other.

The repository's `putIfAbsent` on the key is a second, separate protection. It makes sure two requests with the same key can never both be stored, even in the rare case where they use different ticket types and so take different locks.

I proved the lock matters. When I removed it, the test where many buyers race for a ticket type with capacity 1 failed every time I ran it.

## Why these status codes

| Code | Why |
|---|---|
| 201 | A new ticket was created. The `Location` header points at it |
| 200 on a replay | Nothing new was created, and the buyer gets back exactly what they bought. 201 would be wrong because no resource was created this time |
| 409 for sold out | The request is fine, but it clashes with the current state of the ticket type |
| 409 for the same key with a different request | The request clashes with what the server already holds for that key |
| 400 | The request itself is wrong: a bad body, or a missing or invalid key |
| 404 | The event, ticket type or claim does not exist, or the ids do not belong together |

A sold-out replay returns 409 again. The outcome of a key is fixed once it is recorded, so a client cannot change its answer by retrying. To try again it uses a new key.

## Why I record refusals

A sold-out refusal is saved as a `SOLD_OUT` claim under its key. The business needs the full story when a buyer disputes something: "I tried to buy at 10:02 and was told it was sold out". Without the record there would be nothing to show. It also makes the replay rule simple, because the key has one stored outcome. Refusals do not count against capacity.

## How tiers fit without a rewrite

Capacity, price, the lock and the count all belong to the **ticket type** from day one. A claim points at a ticket type, never at the event. Standard and VIP are just two ticket types on the same event, each with its own capacity and price. Adding a tier is adding a ticket type. The claim code does not change.

## Why cancelling is a status change and not a delete

When a buyer cancels, I do not remove the claim. I change its outcome to `CANCELLED` and record when. The business needs the full story of a purchase, so a cancelled ticket must stay visible in the history.

It also costs no new capacity code. Capacity already counts only `ISSUED` claims, so a claim that becomes `CANCELLED` stops counting and the ticket is free again. Cancel takes the same per-ticket-type lock as claiming, so a claim that is counting tickets never sees a half-done cancel.

The key of a cancelled claim stays reserved. Sending it again gives 409, because the outcome stored under a key is fixed, just like a sold-out refusal. Someone who wants a ticket again sends a new key.

## Why cancelling needs the buyer email

Claim ids are sequential, so without a check anyone could cancel other people's tickets by counting up. The API has no accounts, so the one thing a buyer holds that a stranger does not is the email on the claim. A different email gets the same 404 as a missing claim, so the answer does not reveal which ids exist.

## Honest limits

- **No real authentication.** Cancelling needs the buyer email the claim was made with, but an email is not a secret. Fetching a claim by id needs nothing, and ids are sequential. A real system would check who is asking.
- **Data is in memory.** A restart loses every claim, including the history and the retry protection. That is fine for this lab, but not for a real business.
- **One instance only.** The lock and the key check work inside one running application. With two instances behind a load balancer, each would have its own memory and its own locks, and the same ticket could be sold twice.
- **A hot ticket type is serialised.** In a flash sale for one ticket type, every claim for it queues on the same lock. It is correct, but only as fast as one claim at a time.
- **Claims outlive their ticket type.** Deleting a ticket type does not delete its claims, so the history is kept, but the claim endpoints answer 404 for it because the ticket type no longer exists.
- **The lock objects are never removed.** There is one small object per ticket type that ever had a claim, which is harmless for a few ticket types.

The next step would be a real database. A unique constraint on the idempotency key would replace `putIfAbsent`. An atomic conditional update on the remaining capacity, or a queue for very hot ticket types, would replace the lock. That also works across several instances.
