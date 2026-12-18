# Frontline Tickets: Events API

Starter repository for the **Spring Web Fundamentals** applied lab. Read the lab
brief alongside this repository; it explains the business, what you must deliver,
and how your work is assessed.

## What this is

The working, layered Spring Boot API (Spring Boot 4.1, JDK 21) that Frontline Tickets'
website uses today to list events and the ticket types on sale: controller, service and
repository layers, request and response DTOs with validation, and a global error handler.
It stores data in memory.

## Running it

Needs JDK 21 and Maven.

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
| GET | `/api/events/{eventId}/ticket-types/{ticketTypeId}/claims/{claimId}` | Fetch one issued claim |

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
| Ticket type sold out, or same key with a different request | 409 |
| Invalid body, or missing or invalid `Idempotency-Key` | 400 |
| Unknown event or ticket type, or they do not belong together | 404 |

Send a new `Idempotency-Key` for each new purchase and reuse it only to retry.

## Testing

```bash
mvn test
```

This runs the 12 existing tests and the claim tests, including two concurrency
tests that send 20 requests at the same moment.

## Documentation

- [docs/DESIGN.md](docs/DESIGN.md): the resource model, endpoints, status codes and a trace of a retry
- [docs/design-rationale.md](docs/design-rationale.md): why this design, and its limits
- [docs/test-note.md](docs/test-note.md): what the tests cover and what they do not
- [docs/openapi.json](docs/openapi.json): the generated OpenAPI spec
