<p align="center"><picture><source media="(max-width: 767px)" srcset="docs/assets/banner-phone.svg"><img src="docs/assets/banner.svg" width="100%" alt="TicketLedger: Cinema booking where a seat is sold exactly once. Java 25, Spring Boot 4.2, PostgreSQL 19, Stripe."></picture></p>

TicketLedger is the backend of a cinema booking platform. Selling a ticket looks simple until two people tap the same seat, a client retries after a timeout, or Stripe confirms a payment after the seat was released and sold to someone else. This project is about those moments. PostgreSQL is the only source of truth: there is no Redis, no message broker, and no lock outside the database.

[The hard cases](#the-hard-cases) · [How a booking works](#how-a-booking-works) · [API](#api) · [Run it](#run-it) · [Tests](#tests) · [Limits](#limits) · [Docs](#docs)

## Highlights

- **No double booking.** Seat rows are locked before their status is checked. In the test, five simultaneous requests for one seat give one booking and four conflicts.
- **Safe retries.** Every booking carries an `Idempotency-Key`. A repeat returns the stored response, and the same key with a different body is rejected.
- **The original payer wins.** If a payment is confirmed after the hold expired, the first customer gets the seat back, and anyone who bought it since is cancelled and refunded.
- **Failures leave a trail.** A refund that fails becomes `REFUND_REQUIRED_MANUAL` with an audit entry, not a lost log line.
- **Design first.** 12 architecture documents and 7 decision records, written around failure cases.

## The hard cases

| Case | What happens |
|---|---|
| Two people book the same seat | Rows are locked with `SELECT ... FOR UPDATE`. One request gets 201, the others 409. |
| Deadlock, or a lock held too long | Retried up to 3 times, then 503 so the client can back off |
| The client retries a booking | The first response is returned. No second booking. |
| Stripe sends the same success twice | The payment row is locked first, and a payment already successful is left alone |
| The customer leaves without paying | A job expires the hold and releases the seats |
| Payment succeeds after the hold expired | Seats are reclaimed for the original payer in one transaction |
| That seat was already resold | The later booking becomes `SYSTEM_CANCELLED` and is refunded after commit |
| The automatic refund fails | `REFUND_REQUIRED_MANUAL`, plus an audit entry for an admin |
| Several servers run the same job | ShedLock lets one node run it |
| Two shows overlap on one screen | A PostgreSQL exclusion constraint rejects the second |

The full failure matrix is in [booking failure recovery](docs/architecture/010_booking_failure_recovery.md).

## How a booking works

```mermaid
sequenceDiagram
    participant C as Client
    participant A as API
    participant DB as PostgreSQL
    participant S as Stripe
    C->>A: POST /bookings with Idempotency-Key
    A->>DB: store key, lock seat rows
    alt every seat AVAILABLE
        A->>DB: seats HELD, booking HELD, payment PENDING
        A-->>C: 201 with expiry time
    else a seat is taken
        A-->>C: 409
    end
    S->>A: signed webhook, payment succeeded
    A->>DB: lock payment, then booking
    A->>DB: booking CONFIRMED, seats SOLD
```

The hold lasts 15 minutes. Key, seats, booking and payment are written in one transaction, so a crash leaves all of them or none.

### Booking states

```mermaid
stateDiagram-v2
    [*] --> HELD
    HELD --> CONFIRMED: payment succeeded
    HELD --> EXPIRED: hold ran out
    EXPIRED --> CONFIRMED: late payment, seats reclaimed
    CONFIRMED --> SYSTEM_CANCELLED: displaced by the original payer
    SYSTEM_CANCELLED --> REFUND_REQUIRED_MANUAL: refund failed
    CONFIRMED --> REFUND_INITIATED: admin refund
    REFUND_INITIATED --> REFUNDED
    REFUND_INITIATED --> REFUND_FAILED
```

`Booking.transitionTo` refuses any step that is not on the allowed list, so an illegal jump fails instead of being saved. The diagram shows the main paths; all of them are in [lifecycle states](docs/architecture/002_lifecycle_states.md).

### Reclaiming a seat

Every minute, a job looks at holds that ran out at least 30 seconds ago. If a payment was started, it asks Stripe what happened before touching anything:

- **Failed:** the booking expires and the seats are released.
- **Still pending:** nothing changes until the next run.
- **Succeeded:** the seats go to the original payer. If someone else bought them since, that booking is cancelled in the same transaction, and its refund starts only after the commit.

The buffer covers slow webhooks and clock differences. The trade-offs are in [decision 007](docs/decisions/007_reclamation_and_lock_strategy.md).

### Why these choices

| Choice | Instead of | Reason |
|---|---|---|
| Row locks in PostgreSQL | Redis locks | The lock and the data cannot disagree |
| Virtual threads | WebFlux | Requests mostly wait on locks and I/O, and the code stays plain blocking Java |
| Refunds and email after commit | Calls inside the transaction | A slow gateway never holds seat locks |
| UUIDv7 keys | Random UUIDs | New rows land together in the index |
| Exclusion constraint for showtimes | A check in Java | It also holds when two admins save at once |

## API

Base path `/api/v1`.

| Method | Path | Who |
|---|---|---|
| POST | `/auth/register`, `/auth/login`, `/auth/refresh` | Anyone |
| POST | `/auth/logout` | Signed in |
| POST | `/bookings` | Signed in, with `Idempotency-Key` |
| POST | `/webhooks/payment` | Stripe, by signature |
| POST | `/admin/bookings/{id}/refund` | Admin |
| PATCH | `/admin/showtimes/{id}/status` | Admin |

```sh
curl -X POST localhost:8080/api/v1/bookings \
  -H "Authorization: Bearer $TOKEN" \
  -H "Idempotency-Key: $(uuidgen)" \
  -H "Content-Type: application/json" \
  -d '{"showtimeId": "<uuid>", "seatIds": ["<uuid>", "<uuid>"]}'
```

Every answer has the same shape: `success`, `data`, `error` with a machine-readable code, and `meta` with a request ID. Details: [API contracts](docs/architecture/005_api_contracts.md).

**Security:** access tokens last 15 minutes and refresh tokens are stored hashed. Admins are limited to the theatres they were given. Actuator metrics need the `OWNER` role.

## Run it

Needs JDK 25 and Docker.

```sh
git clone https://github.com/ankitkr-04/ticket-ledger.git
cd ticket-ledger
cp .env.example .env
```

In `.env`, set the `DB_*` values and a `JWT_SECRET` of at least 32 characters. Then:

```sh
docker compose up -d
./gradlew bootRun
```

Flyway creates the schema on the first start. No films or seats are seeded, so add a theatre, screen, showtime and seats before booking. The `dev` profile uses placeholder Stripe keys; the `prod` profile reads `STRIPE_SECRET_KEY` and `STRIPE_WEBHOOK_SECRET`.

## Tests

```sh
./gradlew test    # needs Docker
```

54 tests. Integration tests run against real PostgreSQL through Testcontainers, because an in-memory database does not lock rows the same way.

| Suite | Checks |
|---|---|
| `ConcurrencyIntegrationTest` | Five simultaneous requests for one seat |
| `BookingReclamationIntegrationTest` | Late payments, displaced bookings, failed refunds, the 30-second buffer, repeated reclaims |
| `BookingFlowIntegrationTest` | Register, log in, book, refresh, and the metrics recorded |
| `AdminReconciliationIntegrationTest`, `AdminSecurityIntegrationTest` | Recovery of stuck refunds, and theatre-level access |
| `StripeWebhookAdapterTest`, `WebhookControllerTest` | Signatures and event handling |

## Project layout

```
src/main/java/com/ticketledger
├── api/          controllers
├── service/      booking, reclamation, refunds, schedulers, gateway
├── payment/      Stripe webhook adapter
├── domain/       entities, repositories, events, state rules
├── security/     JWT and access rules
├── aspect/       business metrics
└── exception/    one error format
docs/
├── architecture/ 12 design documents
└── decisions/    7 decision records
```

## Limits

- **Designed, not built yet:** reading a booking's status, retrying a payment, and cancelling as a customer. The flows are documented but have no endpoints.
- **No browsing endpoints** for films, showtimes or free seats.
- **No load test yet.** Correctness under concurrency is tested; throughput is not measured.
- **Email is a mock** that writes to the log.

## Docs

Start with the [reading order](docs/README.md), then:

[Problem statement](docs/architecture/001_problem_statement.md) · [Lifecycle states](docs/architecture/002_lifecycle_states.md) · [Sequence flows](docs/architecture/003_sequence_flows.md) · [Schema](docs/architecture/004_database_schema.md) · [Distributed locking](docs/architecture/012_distributed_locking.md) · [Metrics](docs/architecture/011_metrics_catalog.md) · [Decisions](docs/decisions)
