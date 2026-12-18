# Test note

## What is covered

All tests use the same style as the existing ones: `@SpringBootTest`, `MockMvc`, and a fresh application context for each test (`@DirtiesContext`), so the seed data is always the same.

**`ClaimApiTest` (47 tests)**

| Area | What is checked |
|---|---|
| Happy path | 201, a `Location` header pointing at the new claim, and the correct body |
| Replay | Same key and same body gives 200 and the same claim id. Only one ticket is issued. A replay that differs only in email case or name spaces still counts as the same request. Two different keys with the same body give two tickets |
| Key clash | Same key with a different body gives 409. Same key on a different ticket type gives 409 |
| Sold out | 409 when the ticket type is full. The same key replayed gives 409 again. The refusal is stored in the history as `SOLD_OUT` and does not use up capacity. An already issued claim replayed after the sell-out still gives 200 |
| Not found | 404, with the exact error message, for an unknown event, an unknown ticket type, a ticket type under another event, and a ticket type whose event was deleted |
| Validation | 400 with field detail for a blank name, a name over 100 characters, a bad email and an email over 254 characters. 400 for a missing, blank or over-long `Idempotency-Key`. A key of exactly 255 characters is accepted |
| GET one claim | 200 for an issued claim (with its outcome) and for a sold-out refusal. 404 for a missing claim and for the wrong ticket type |
| Cancel | 200 and the claim becomes `CANCELLED` with a `cancelledAt` time. The ticket is given back, so a claim that was refused for sold out can succeed afterwards. Cancelling twice is 200 and changes nothing. Cancelling a sold-out refusal is 409. Replaying the key of a cancelled claim is 409 and issues nothing. 404 for a missing claim or the wrong ticket type |
| History list | Oldest first. Includes sold-out refusals and cancelled claims. Empty list when there are no claims. Filter by `outcome` and by `buyerEmail` ignoring case. 400 with an `ApiError` body for an unknown outcome or an id that is not a number. 404 for an unknown event or ticket type, or for a ticket type that was deleted |

**`ClaimFingerprintTest` (6 tests)**

Plain unit tests. The same request gives the same fingerprint, a different ticket type gives a different one, and moving a character across the name and email boundary (name `A;B` with email `c` against name `A` with email `B;c`) or between the ticket type id and the name gives a different one. The value is 64 hex characters without the buyer's text in it, and two instances use different secret keys.

**`ClaimRepositoryTest` (6 tests)**

Plain unit tests of ids, the key being taken, finding by id and key, listing one ticket type oldest first, counting only issued claims, and the count dropping when a claim is cancelled.

**`ClaimConcurrencyTest` (2 tests)**

Both use an `ExecutorService` with 20 threads and a start latch, so all requests are released at the same moment. There are no sleeps.

- 20 threads with the same key: exactly one 201, the rest 200 with the same claim id, and one issued claim in the store.
- 20 threads with different keys for a ticket type with capacity 1: exactly one 201, nineteen 409, and one issued claim in the store.

I checked that the second test can fail. With the per-ticket-type lock removed, it failed on three runs out of three. With the lock in place it passes.

The 12 existing tests are untouched and still pass.

## What is not covered

- **Persistence.** Data is in memory. Nothing is tested about restarts, because everything is lost on restart by design.
- **More than one instance.** The lock and the key check only work inside one running application. Two instances behind a load balancer are not tested and would not be safe.
- **Load.** There is no load or performance test. 20 threads show the logic is correct, not how it behaves under a real flash sale.
- **Thread timing.** Concurrency tests can only show that a race is found, not prove that none exists. The lock-removal check above is the evidence that the test has teeth.
- **Real HTTP.** Tests use `MockMvc`, so there is no real network, servlet container or header parsing from a real client.
- **Capacity changes.** Lowering a ticket type's capacity below the number already issued is not tested.
- **Paging.** The history list has no paging, so a very large list is not tested.
- **Cancel racing a claim.** Cancel takes the same lock as claiming, but I did not write a concurrency test for a cancel and a claim at the same moment. The result of that race depends on which request arrives first, so the test would not have one fixed answer.
