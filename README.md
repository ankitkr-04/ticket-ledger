<p align="center"><picture><source media="(max-width: 767px)" srcset="docs/assets/banner-phone.svg"><img src="docs/assets/banner.svg" width="100%" alt="TicketLedger: Cinema booking where a seat is sold exactly once. Java 25, Spring Boot 4.2, PostgreSQL 19, Stripe."></picture></p>

TicketLedger is the backend of a cinema booking platform. Selling a ticket looks simple until two people tap the same seat, a client retries after a timeout, or Stripe confirms a payment after the seat was released and sold to someone else. This project is about those moments. PostgreSQL is the only source of truth: there is no Redis, no message broker, and no lock outside the database.

[The hard cases](#the-hard-cases) · [How a booking works](#how-a-booking-works) · [API](#api) · [Run it](#run-it) · [Tests](#tests) · [Limits](#limits) · [Docs](#docs)

## Highlights

- **No double booking.** Seat rows are locked before their status is checked. In the test, five simultaneous requests for one seat give one booking and four conflicts.
- **Safe retries.** Every booking carries an `Idempotency-Key`. A repeat returns the stored response, and the same key with a different body is rejected.
- **Nobody pays another price than they saw.** A booking names the total and the start that were on the screen. If one has changed, nothing is held.
- **Nobody loses a seat to a late payment.** If a payment is confirmed after the hold expired, the customer gets the seats only if all are still free, and otherwise the money back.
- **A refund is never lost and never paid twice.** It is stored before Stripe is asked, repeated until the answer is clear, and given to a person after a day.
- **A cancelled show pays everybody back.** Cancelling is one short step, and a job ends the bookings one by one, also after a crash.
- **One ticket opens the door once.** Each seat has its own code, and an entry and a refund of the same booking can never both win.
- **A stolen password is not enough to refund.** Admin work needs an authenticator app, and each login can be ended at once.
- **A mail is never lost with a crash.** It is saved in the same transaction as the booking or refund that it tells about.
- **Honest about its state.** What is missing or known to be wrong is written down in the [roadmap](docs/roadmap.md).

## The hard cases

| Case | What happens |
|---|---|
| Two people book the same seat | Rows are locked with `SELECT ... FOR UPDATE`. One request gets 201, the others 409. |
| Deadlock, or a lock held longer than 3 seconds | Retried up to 3 times, then 503 so the client can back off |
| The client retries a booking | The first response is returned. No second booking. |
| One customer books twice in a show at the same moment | One gets the seats. The other is told about the unpaid booking. |
| An admin moves a show or changes a price while somebody books | The booking gets the old show or is refused, never a mixture |
| Stripe sends the same success twice | The payment row is locked first, and a payment already successful is left alone |
| The customer leaves without paying | A job closes the payment at Stripe, and only then releases the seats |
| The customer cancels before paying | The payment is closed at Stripe first. If Stripe is silent, the seats stay held. |
| A customer cancels a ticket in time | The full amount goes back. The seats are free when the money is paid, not before. |
| The same ticket is shown at two doors at once | One gets in. The other door learns when the first entry was. |
| Somebody comes in while the booking is refunded | The booking is locked, so the first one counts |
| A customer deletes the account while paying | Either the ticket is there first and the account stays, or the money goes back |
| A theatre cancels a show with sold tickets | The show is over at once. Each booking is ended in its own transaction, with a refund and a mail. |
| The bank is still checking when the hold ends | The seats wait up to 5 more minutes, once |
| A customer is charged twice for one booking | The second charge is paid back, and the ticket stays valid |
| Payment succeeds after the hold expired | The customer gets the seats if all are still free |
| One of the seats was taken since | Whoever has it keeps it, and the late payment is refunded after commit |
| A bug tries to give a seat to a second booking | A unique index in PostgreSQL refuses it |
| Stripe does not answer a refund | It stays open. A job looks it up at Stripe and repeats it only if it is not there. |
| Stripe refuses a refund | The ticket is valid again, and a customer who had cancelled gets a mail. For a late payment or a cancelled show there is no ticket, so a person is told. |
| A customer asks the bank for the money back | The owner is told in time to answer. What the bank has paid is counted, so nobody pays it twice. |
| All connections to the database are in use | 503 with `Retry-After` after 5 seconds. Jobs stop and go on at their next run. |
| The application stops between a payment and its mail | The mail is a row in the database, and a job sends it |
| Somebody registers with a foreign email | Nothing happens without the code from that mailbox, and the answer does not tell whether the email has an account |
| A refresh token comes twice | Somebody may have a copy, so the session ends |
| Several servers run the same job | ShedLock lets one node run it |
| Two shows overlap on one screen | A PostgreSQL exclusion constraint rejects the second |
| The seat plan or the price list changes | Shows that exist keep their copies |

All cases, and what is not covered yet, are in [failure recovery](docs/failure-recovery.md).

## How a booking works

```mermaid
sequenceDiagram
    participant C as Client
    participant A as API
    participant DB as PostgreSQL
    participant S as Stripe
    C->>A: GET /showtimes/{id}/seats, then /seats/taken every few seconds
    C->>A: POST /bookings with Idempotency-Key
    A->>DB: store key, lock seat rows
    alt every seat AVAILABLE, price and start as seen
        A->>DB: seats HELD, booking HELD, payment PENDING
        A-->>C: 201 with expiry time
    else a seat is taken, or something has changed
        A-->>C: 409
    end
    C->>A: POST /bookings/{id}/payment
    A->>S: open the payment, outside any transaction
    A-->>C: 200 with clientSecret
    C->>S: pays
    S->>A: signed webhook, payment succeeded
    A->>DB: lock payment, then booking
    A->>DB: booking CONFIRMED, seats SOLD
```

The hold lasts 10 minutes, unless the theatre has chosen 5 to 15 for this show. Key, seats, booking and payment are written in one transaction, so a crash leaves all of them or none.

### Booking states

```mermaid
stateDiagram-v2
    [*] --> HELD
    HELD --> CONFIRMED: payment succeeded
    HELD --> EXPIRED: hold ran out
    HELD --> CANCELLED: cancelled before paying
    EXPIRED --> CONFIRMED: late payment, seats still free
    EXPIRED --> REFUND_REQUIRED: late payment, a seat is taken
    CANCELLED --> REFUND_REQUIRED: money came all the same
    REFUND_REQUIRED --> REFUNDED
    REFUND_REQUIRED --> REFUND_REQUIRED_MANUAL: refused or unclear
    CONFIRMED --> REFUND_INITIATED: cancelled, or admin refund
    CONFIRMED --> REFUND_REQUIRED: show cancelled
    REFUND_INITIATED --> REFUNDED
    REFUND_INITIATED --> CONFIRMED: refused
    REFUND_INITIATED --> REFUND_FAILED: unclear
    CONFIRMED --> COMPLETED: show is over
```

`Booking.transitionTo` refuses any step that is not on the allowed list, so an illegal jump fails instead of being saved. The diagram shows the main paths; all of them are in [booking lifecycle](docs/booking-lifecycle.md).

### When a hold runs out

Every minute, a job looks at holds that ran out at least 30 seconds ago. If the customer had opened the payment, it asks Stripe before touching anything:

- **Paid:** the booking is confirmed, because the seats were still held for it. If the show has begun by then, the money goes back.
- **Nobody is paying:** the payment is closed at Stripe, then the seats are released.
- **The bank is checking, or Stripe does not answer:** the seats wait up to 5 more minutes, but never past the start of the show. Then they are released.

A second job keeps asking about every payment that is neither paid nor surely closed. [Decision 011](docs/decisions/011_payments_are_closed_before_seats_are_freed.md) gives the reasons, and [decision 008](docs/decisions/008_late_payments_never_displace.md) says who gets the seats if money still arrives late.

### Why these choices

| Choice | Instead of | Reason |
|---|---|---|
| Row locks in PostgreSQL | Redis locks | The lock and the data cannot disagree |
| Virtual threads | WebFlux | Requests mostly wait on locks and I/O, and the code stays plain blocking Java |
| Refunds after commit | Calls inside the transaction | A slow gateway never holds seat locks |
| Cancelling a show in one short step, [and a job for its bookings](docs/decisions/019_cancelling_a_show_is_one_short_step.md) | One big transaction | A full theatre blocks nobody, and a crash loses nothing |
| Mails as rows in the database | A message broker | One commit decides about the change and its mail |
| Sessions checked in the database | Tokens that are valid until they run out | Logout and lost rights work at once |
| UUIDv7 keys | Random UUIDs | New rows land together in the index |
| Each show has [copies of seats and prices](docs/decisions/017_a_show_copies_its_seats_and_prices.md) | Looking them up in the theatre | A change never touches a ticket that is sold |
| [Two answers for the seat map](docs/decisions/018_the_seat_map_is_public_and_is_two_answers.md) | One with everything | The room is sent once, and every few seconds only the taken seats |
| [One code for each seat](docs/decisions/020_each_seat_has_its_own_ticket_code.md), looked up at the door | Signed tickets that work offline | A refund or an entry at another door counts at once |
| Exclusion constraint for showtimes | A check in Java | It also holds when two admins save at once |

## API

Base path `/api/v1`.

| Method | Path | Who |
|---|---|---|
| POST | `/auth/register`, `/auth/login`, `/auth/google`, `/auth/password/forgot`, `/auth/refresh` | Anyone |
| POST | `/auth/logout`, `/auth/password`, `/auth/second-factor` | Signed in |
| GET, DELETE | `/auth/sessions` | Signed in |
| GET | `/cities`, `/theaters`, `/movies`, `/showtimes` | Anyone |
| GET | `/showtimes/{id}/seats`, `/showtimes/{id}/seats/taken` | Anyone |
| POST | `/bookings` | Signed in, with `Idempotency-Key` |
| GET | `/bookings`, `/bookings/{id}` | The customer who made them |
| POST | `/bookings/{id}/payment`, `/bookings/{id}/cancel` | The customer who made it |
| GET | `/bookings/{id}/tickets` | The customer who made it |
| GET, PATCH, DELETE | `/me` | Signed in |
| POST | `/webhooks/stripe` | Stripe, by signature |
| POST | `/admin/bookings/{id}/refund`, `/admin/showtimes/{id}/cancel` | Admin |
| | `/admin/...`: screens, seat plans, prices, movies, shows, bookings, refunds, log | Admin |
| POST | `/admin/theaters/{id}/check-ins` | Admin |
| POST | `/owner/refunds/{id}/settle` | Owner |
| POST | `/owner/users/{id}/disable` | Owner |
| | `/owner/...`: theatres, invitations, admins and their access, refunds, disputes, logs | Owner |

These are the most important ones; the [API guide](docs/api.md#endpoints) has all.

```sh
curl -X POST localhost:8080/api/v1/bookings \
  -H "Authorization: Bearer $TOKEN" \
  -H "Idempotency-Key: $(uuidgen)" \
  -H "Content-Type: application/json" \
  -d '{"showtimeId": "<uuid>", "seats": ["F11", "F12"],
       "expected": {"total": {"amount": "500.00", "currency": "INR"}, "startTime": "2027-01-10T18:30:00+05:30"}}'
```

Errors follow RFC 9457, with a machine-readable `code` and the request ID. Details: [API guide](docs/api.md).

**Security:** each login is a session that has a fixed end and can be ended at once, on one device or on all. Access tokens last 15 minutes, each refresh token works once and is stored hashed, and passwords use Argon2id. An account works only after its email is confirmed. New passwords are checked against a public list of leaked ones, and too many wrong passwords lead to a pause. Admins are limited to the theatres they were given and need an authenticator app. Metrics are on a port of their own that only the same computer reaches. The application logs in to PostgreSQL with [a user that may change rows, but no tables](docs/decisions/021_the_application_has_few_rights_in_the_database.md).

## Run it

Needs JDK 25 and Docker.

```sh
git clone https://github.com/ankitkr-04/ticket-ledger.git
cd ticket-ledger
cp .env.example .env
```

In `.env`, set `DB_PASSWORD` to anything, and `DB_APP_PASSWORD`, `JWT_SECRET` and `SECOND_FACTOR_KEY` each to a value from `openssl rand -hex 32`. Then:

```sh
docker compose up -d
./gradlew bootRun
```

Open <http://localhost:8080/swagger-ui/index.html> to see and try the API. Mails land in a mailbox at <http://localhost:8025>. Flyway creates the tables on the first start. [Getting started](docs/getting-started.md) goes from the empty database to a paid booking, through the API alone.

## Tests

```sh
./gradlew test    # needs Docker
```

More than 1,000 tests. Integration tests run against real PostgreSQL through Testcontainers, because an in-memory database does not lock rows the same way. GitHub runs all of them after each push that changes more than documents.

| Suite | Checks |
|---|---|
| `BookingRaceIntegrationTest` | Simultaneous requests for one seat, repeated requests, lock timeouts |
| `SeatOwnershipIntegrationTest` | Late payments, seats during a refund, pausing against booking, lock order, the database guard |
| `BookingCancellationIntegrationTest` | Cancelling against a webhook, a job and the opening of the payment, late money |
| `TicketCancellationIntegrationTest`, `ShowCancellationIntegrationTest` | Customers and theatres cancel: at once, with a refused refund, with a job that stops or runs twice |
| `ShowChangeInTheLastMomentIntegrationTest` | A show that is paused or cancelled while somebody decides about a booking |
| `CheckInIntegrationTest`, `BookingCompletionIntegrationTest` | One ticket at several doors, an entry against a refund, bookings after the show |
| `AccountDeletionIntegrationTest`, `EmailChangeIntegrationTest`, `OwnAccountIntegrationTest`, `UserBlockingIntegrationTest` | Deleting against booking and paying, another email, the last way to log in, blocked customers |
| `RefundSettlementIntegrationTest`, `ReportIntegrationTest` | Refunds settled by hand, and who may read what |
| `DisputeIntegrationTest` | Customers who ask their bank for the money, and who has it in the end |
| `PressureIntegrationTest`, `DatabaseUsersIntegrationTest` | No free connection, admins at a busy show, what the application may do in the database |
| `BookingRulesIntegrationTest`, `OneHoldPerShowIntegrationTest` | Another price or start than the customer saw, limits for one customer |
| `FromNothingToAHoldIntegrationTest` | From no theatre to a held seat, through the API |
| `ShowtimePlanningIntegrationTest`, `ShowtimeRaceIntegrationTest` | Drafts, copies, overlaps, admins against bookings |
| `PriceLineTest`, `PriceListIntegrationTest`, `SeatPlanIntegrationTest` | Which price counts, wrong plans and lists, two admins at once |
| `PublicShowsIntegrationTest`, `PublicSeatsIntegrationTest` | What visitors see, and what they never see |
| `RouteTableIntegrationTest` | One table of all routes: who may call each, which right it asks for, whether it needs a fresh code |
| `ForeignTheaterIntegrationTest`, `ForeignCustomerIntegrationTest` | Every endpoint with an ID, called by an admin of another theatre or by another customer |
| `BookingCleanupIntegrationTest`, `EndOfHoldIntegrationTest` | Expired holds, asking Stripe first, the extra minutes, the 30-second buffer |
| `PaymentOpeningIntegrationTest`, `PaymentFollowUpIntegrationTest` | Opening a payment, a silent provider, payments that are not surely closed |
| `SecondChargeIntegrationTest` | A second charge never touches the ticket |
| `EndpointAccessIntegrationTest` | Every closed endpoint without the authenticator app, paths without an endpoint, and `HEAD` |
| `RegistrationIntegrationTest`, `ForgottenPasswordIntegrationTest`, `CodeLimitsIntegrationTest` | Codes by mail: foreign emails, five tries, at once, limits |
| `SecondFactorIntegrationTest`, `GoogleLoginIntegrationTest`, `GoogleTokensTest` | Authenticator apps, recovery codes, tokens of Google |
| `LoginProtectionIntegrationTest`, `PasswordIntegrationTest` | Pauses after wrong passwords, leaked passwords |
| `MailIntegrationTest`, `CodeMailIntegrationTest` | A mail server that is away, two servers at once, codes that are stored nowhere |
| `SessionIntegrationTest`, `SessionMigrationIntegrationTest` | Logout, stolen tokens, the end of a session, disabled and deleted users, old accounts |
| `BookingFlowIntegrationTest` | Register, log in, book, refresh, and the metrics recorded |
| `AdminRefundIntegrationTest`, `RefundProcessingIntegrationTest`, `RefundEventIntegrationTest` | Refunds: repeated requests, timeouts, lost servers, late failures |
| `TheaterIsolationIntegrationTest`, `AdminRightsIntegrationTest`, `InvitationIntegrationTest` | Access to theatres, invitations, giving and taking rights, old codes of removed admins |
| `SlowRequestIntegrationTest` | Requests that are still arriving when the login ends, or that never end |
| `ForeignTextInMailsTest` | No link that somebody else typed gets into a mail of ours |
| `StripeWebhookAdapterTest`, `WebhookControllerTest` | Signatures and event handling |
| `WebhookIntegrationTest` | Repeated and unreadable messages, wrong amounts, deleted customers |

## Project layout

```
src/main/java/com/ticketledger
├── api/          routes and API documentation as interfaces, each beside its controller
├── dto/          requests and responses
├── service/      login, accounts, rights, theatres and shows, booking, payments, refunds, mails, schedulers, Stripe
├── domain/       entities, repositories, events, state rules
├── security/     filter chains, tokens, passwords, rules for the second factor
├── config/       typed and validated settings
└── exception/    one exception, one list of error codes
docs/             guides, design documents, decision records
```

`api`, `dto` and the integration tests use the same topics as subfolders: `login`, `account`, `rights`, `cinema`, `show`, `booking`, `payment`, `refund`.

## Limits

This project is in development and has not run in production.

- **No real money yet.** Paying and refunding were tried in Stripe's test mode, by hand. The automatic tests use a stand-in, there is no frontend to pay with, and cards are the only payment method.
- **Not built yet:** a frontend, smaller roles such as for the staff at the door, and a check of tickets without a connection.
- **No load test yet.** Correctness under concurrency is tested; throughput is not measured.
- **Mails are plain text.** Sending real ones and signing in with Google were tried by hand only once, with one mail service and one account.

The [roadmap](docs/roadmap.md) has the order of work and the known gaps.

## Docs

[Getting started](docs/getting-started.md) · [API guide](docs/api.md) · [Booking lifecycle](docs/booking-lifecycle.md) · [Failure recovery](docs/failure-recovery.md) · [Database](docs/database.md) · [Operations](docs/operations.md) · [Roadmap](docs/roadmap.md) · [Design documents and decisions](docs/README.md#design-documents)

## Security and licence

Please report vulnerabilities privately, as described in the [security policy](SECURITY.md). The code is available under the [MIT licence](LICENSE.md).
