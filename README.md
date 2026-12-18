# Frontline Tickets: Events API

A Spring Boot API for Frontline Tickets that lists events and the ticket types on sale,
and lets a buyer claim a ticket safely: a retried request never issues a second ticket, a
sold-out ticket type is refused clearly, and every attempt is kept so a disputed purchase
can be reconstructed.

## What this is

A layered Spring Boot 4.1 API (controller, service and repository layers, request and
response DTOs with validation, and a global error handler). It stores data in memory, so
everything is lost when the application stops, and the claim locking only works inside one
running instance.

## Running it

Needs JDK 21 or newer and Maven. The project compiles for Java 21 (`java.version` in
`pom.xml`), and the tests were run with Maven 3.9.16 on JDK 25.0.5.

```bash
mvn spring-boot:run      # starts the API on http://localhost:8080
mvn test                 # runs all tests, old and new
```

The API description is at `http://localhost:8080/swagger-ui.html`, and the raw
OpenAPI spec is at `http://localhost:8080/v3/api-docs`. A saved copy is in
[docs/openapi.json](docs/openapi.json).

## The endpoints today

| Method | Path | What it does |
| --- | --- | --- |
| GET | `/api/events` | List the events |
| GET | `/api/events/{id}` | Fetch one event |
| POST | `/api/events` | Add an event |
| PUT | `/api/events/{id}` | Change an event |
| DELETE | `/api/events/{id}` | Remove an event |
| GET | `/api/events/{eventId}/ticket-types` | List an event's ticket types |
| GET | `/api/events/{eventId}/ticket-types/{id}` | Fetch one ticket type |
| POST | `/api/events/{eventId}/ticket-types` | Add a ticket type |
| PUT | `/api/events/{eventId}/ticket-types/{id}` | Change a ticket type |
| DELETE | `/api/events/{eventId}/ticket-types/{id}` | Remove a ticket type |
| POST | `/api/events/{eventId}/ticket-types/{ticketTypeId}/claims` | Claim one ticket (needs an `Idempotency-Key` header) |
| GET | `/api/events/{eventId}/ticket-types/{ticketTypeId}/claims` | List the claim history (optional `outcome` and `buyerEmail` filters) |
| GET | `/api/events/{eventId}/ticket-types/{ticketTypeId}/claims/{claimId}` | Fetch one claim, whatever its outcome |
| POST | `/api/events/{eventId}/ticket-types/{ticketTypeId}/claims/{claimId}/cancel` | Cancel an issued claim and give the ticket back |

The website depends on the event and ticket type endpoints, and the existing tests
describe how they behave today. They are unchanged.

## Claiming a ticket

A claim is a purchase of one ticket of a ticket type. Each ticket type has its own
capacity, so standard and VIP tickets are just different ticket types.

```bash
curl -i -X POST http://localhost:8080/api/events/2/ticket-types/3/claims \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: 7c9e6679-7425-40de-944b-e07fc1f90ae7" \
  -d '{"buyerName":"Ama Mensah","buyerEmail":"ama@example.com"}'
```

| Result | Status |
| --- | --- |
| Ticket issued (with a `Location` header) | 201 |
| Same key and same request sent again: the original claim, no new ticket | 200 |
| Ticket type sold out, same key with a different request, or the key of a cancelled claim | 409 |
| Invalid body, or missing or invalid `Idempotency-Key` | 400 |
| Unknown event or ticket type, or they do not belong together | 404 |

Send a new `Idempotency-Key` for each new purchase and reuse it only to retry.

## Improvement beyond the brief: claim history and cancelling

```bash
# Everything that happened on a ticket type, oldest first (refusals and cancellations included)
curl "http://localhost:8080/api/events/2/ticket-types/3/claims"

# Only the sold-out refusals, or only one buyer
curl "http://localhost:8080/api/events/2/ticket-types/3/claims?outcome=SOLD_OUT"
curl "http://localhost:8080/api/events/2/ticket-types/3/claims?buyerEmail=ama@example.com"

# Cancel claim 1: the claim stays in the history as CANCELLED and the ticket becomes available again
curl -X POST "http://localhost:8080/api/events/2/ticket-types/3/claims/1/cancel"
```

Cancelling twice is safe (200). Cancelling a sold-out refusal gives 409. A claim's outcome is
`ISSUED`, `SOLD_OUT` or `CANCELLED`, and only `ISSUED` claims use up capacity.

## Security and data exposure

The API has no authentication, as before. The claim history list returns every buyer's name
and email for a ticket type, so run it only inside a trusted network or put authentication in
front of it. Buyer names are limited to 100 characters and emails to 254. The claim service
logs claim and ticket type ids only, never buyer details.

## Behaviour I changed on purpose

- `GET .../claims/{claimId}` returns any claim (issued, cancelled or a sold-out refusal),
  because the history needs it. It was written to return only issued claims.
- `ClaimResponse` gained `outcome` and `cancelledAt`. No field was removed or renamed.
- A path or query value of the wrong type (for example `/events/abc` or `outcome=REFUNDED`) used to get Spring's
  default 400 body. It now gets the same `ApiError` body as every other error, with the status still 400.

The event and ticket type endpoints, their tests and their OpenAPI description are unchanged.

## Testing

```bash
mvn test
```

This runs 73 tests: the 12 existing ones, 47 claim API tests, 2 concurrency tests that send
20 requests at the same moment, 6 repository tests and 6 fingerprint tests. Details are in
[docs/test-note.md](docs/test-note.md).

## Project layout

```
src/main/java/com/frontline/tickets/
  TicketsApiApplication.java
  config/      ClockConfig
  controller/  EventController, TicketTypeController, ClaimController
  dto/         Event*, TicketType* and Claim* request, response and result records
  exception/   NotFoundException, SoldOutException, IdempotencyConflictException,
               InvalidIdempotencyKeyException, ClaimCancelledException,
               ClaimNotCancellableException
  model/       Event, TicketType, Claim, ClaimOutcome
  repository/  EventRepository, TicketTypeRepository, ClaimRepository
  service/     EventService, TicketTypeService, ClaimService, ClaimFingerprint
  web/         GlobalExceptionHandler
src/test/java/com/frontline/tickets/
  EventApiTest, TicketTypeApiTest      the original tests, unchanged
  ClaimApiTest, ClaimConcurrencyTest   the claim tests
  service/ClaimFingerprintTest
docs/          DESIGN.md, RATIONALE.md, test-note.md, openapi.json
```

## Configuration

| Property | Default | Meaning |
| --- | --- | --- |
| `server.port` | `8080`, or the `SERVER_PORT` environment variable | Port the API listens on |
| `claims.idempotency-key.max-length` | `255` | Longest accepted `Idempotency-Key` |

## Order of work

Commits, oldest first: `67b5542` starter kit, `c6f7d41` design note written before any code,
`55ea16f` claim model and repository, `3dbe53c` claim controller, `c3b96a9` claim tests. The
improvement follows the same order: `e10fb7e` design, `cdc4c6a` code, `d0639d1` tests.

## Documentation

- [docs/DESIGN.md](docs/DESIGN.md): the resource model, endpoints, status codes and a trace of a retry
- [docs/RATIONALE.md](docs/RATIONALE.md): why this design
- [docs/test-note.md](docs/test-note.md): what the tests cover and what they do not
- [docs/openapi.json](docs/openapi.json): the generated OpenAPI spec
