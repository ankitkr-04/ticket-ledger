# Getting started

For developers who want to run TicketLedger and change it.

## What you need

- **JDK 25**
- **Docker**, for the local database and for the integration tests

Gradle comes with the project (`./gradlew`).

## First start

```sh
git clone https://github.com/ankitkr-04/ticket-ledger.git
cd ticket-ledger
cp .env.example .env
```

Fill in two values in `.env`:

| Variable | Value |
|---|---|
| `DB_PASSWORD` | Anything. Docker creates the database with it. |
| `JWT_SECRET` | At least 32 characters, for example from `openssl rand -hex 32` |

```sh
docker compose up -d
./gradlew bootRun
```

Flyway creates the tables on the first start. Check that it runs:

```sh
curl localhost:8080/actuator/health
```

Then open **<http://localhost:8080/swagger-ui/index.html>** to see and try every endpoint. Swagger is only on in the `dev` profile.

## Try a booking

There are no endpoints yet that create films, showtimes or seats. The data of the tests works for a first try:

```sh
docker exec -i ticketledger-db sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
  < src/test/resources/sql/seed_test_data.sql
```

Create an account. The answer contains an `accessToken`:

```sh
curl -X POST localhost:8080/api/v1/auth/register \
  -H "Content-Type: application/json" \
  -d '{"email": "me@example.com", "password": "a-long-password"}'
```

Hold two seats with it:

```sh
TOKEN=<accessToken>
curl -X POST localhost:8080/api/v1/bookings \
  -H "Authorization: Bearer $TOKEN" \
  -H "Idempotency-Key: $(uuidgen)" \
  -H "Content-Type: application/json" \
  -d '{"showtimeId": "01937b5c-a444-7000-8000-444444444444",
       "seatIds": ["01937b5c-a555-7000-8000-555555555551", "01937b5c-a555-7000-8000-555555555552"]}'
```

Send it again and you get `409 SEAT_ALREADY_BOOKED`, because `uuidgen` made a new key. After 10 minutes a job releases the seats. The seeded showtime starts one day after you load it.

### Pay for it in Stripe's test mode

There is no frontend yet, so the [Stripe CLI](https://docs.stripe.com/stripe-cli) plays the customer. It also brings Stripe's messages to your computer, so you need no public address.

1. Run `stripe login` and choose a sandbox. Put its test key into `.env` as `STRIPE_SECRET_KEY`.
2. Start this and leave it running. It prints a secret, which stays the same: put it into `.env` as `STRIPE_WEBHOOK_SECRET`, then start the application again.

   ```sh
   stripe listen --latest \
     --events=payment_intent.succeeded,payment_intent.payment_failed,refund.created,refund.updated,refund.failed \
     --forward-to localhost:8080/api/v1/webhooks/stripe
   ```

3. Hold seats as above and open the payment. The part of `clientSecret` before `_secret_` is the ID of the payment at Stripe.

   ```sh
   curl -X POST localhost:8080/api/v1/bookings/<bookingId>/payment -H "Authorization: Bearer $TOKEN"
   stripe payment_intents confirm <pi_...> --payment-method pm_card_visa
   ```

The booking is now `CONFIRMED`. `pm_card_chargeDeclinedInsufficientFunds` is declined, and the refund of a payment with `pm_card_refundFail` fails after about two minutes.

Stripe refuses very small amounts, about 0.50 USD for an account in the USA. If opening gives `502`, start the application with a higher price, for example `TICKETLEDGER_BOOKING_BASEPRICE=200`.

### If it does not start

| Message | Cause |
|---|---|
| `must have at least 32 characters. Set JWT_SECRET` | The secret in `.env` is missing or too short |
| `Set DB_PASSWORD in .env` | `docker compose` found no password |
| `password authentication failed` | The password changed after the first start. Docker only uses it when it creates the volume. |
| `Some active accounts have emails that differ only in upper and lower case` | From migration V14, which has changed nothing yet. Keep one account of each group, change the email of the others or delete them, and start again. |
| `Port 5432 is already allocated` | Another PostgreSQL is running. Set `DB_PORT` in `.env` to a free port. |

## Commands

| Command | What it does |
|---|---|
| `./gradlew bootRun` | Starts the application with the `dev` profile |
| `./gradlew compileTestJava spotlessCheck` | Quick check: compiler, Error Prone, NullAway, formatting |
| `./gradlew test` | All tests. Needs Docker. |
| `./gradlew check` | Everything above |
| `./gradlew spotlessApply` | Formats Java, SQL, YAML, Gradle and Markdown |
| `./gradlew dependencyUpdates` | Lists newer library versions |

Turn on the Git hook once per clone. It formats what you commit and stops files that can hold secrets:

```sh
git config core.hooksPath .githooks
```

## Where things are

```
src/main/java/com/ticketledger
├── api/              one interface per area: routes and API documentation
│   └── controller/   their implementations, kept thin
├── service/          the rules
│   ├── booking/      create, pay, expire, ask for a refund, who owns a seat
│   ├── refund/       pay money back and keep track of it
│   ├── scheduler/    background jobs
│   └── gateway/      calls to Stripe
├── payment/          calls from Stripe (webhooks)
├── domain/           entities, repositories, states, events
├── security/         filter chains, tokens, passwords
├── config/           typed settings, one record per topic
├── exception/        ErrorCode, ApplicationException and their handler
├── filter/ aspect/   request ID, business metrics
└── dto/              requests and responses
```

To follow one request from start to end, read `BookingApi`, `BookingController`, `BookingCreationService` in this order.

## How the code is written

**Errors.** Throw `ApplicationException` with an `ErrorCode`. The code holds the HTTP status and the text for the client. Details for the log go into the second argument; they never reach the client.

**Settings.** Add them to a record in `config/` with a validation rule. A wrong value then stops the start instead of failing at night. Times are `Duration` values such as `15m`, except Hikari's own settings, which are plain milliseconds.

**Nulls.** Everything is non-null unless it is marked `@Nullable`. NullAway stops the build otherwise.

**Database changes.** Add a new file in `src/main/resources/db/migration`. Never edit one that was applied, not even a comment: Flyway compares checksums. Hibernate only checks that the entities match the tables; it never changes them.

**New endpoint.** Put route and documentation into the interface in `api/`, list its errors with `@ApiError`, and implement it in the `controller` package below. A new path needs a token unless you add it to `PUBLIC_PATHS` in `SecurityConfig`.

**Seats, bookings, payments.** Keep the [lock order](booking-lifecycle.md#lock-order), and add a test that fails without your change.

## Tests

Integration tests carry `@IntegrationTest`. It starts the whole application on a random port with a real PostgreSQL in Docker, and Stripe replaced by a mock. You do not start or configure a database for them:

- [Testcontainers](https://testcontainers.com) starts the container and removes it afterwards. It never touches your development database.
- The image is read from `docker-compose.yaml`, so tests and development always use the same PostgreSQL version.
- All test classes share one application and one container. A class that adds its own mock or property starts a second application, which costs about 20 seconds.

An in-memory database such as H2 is not used, because it does not lock rows like PostgreSQL. The tests would pass and prove nothing.
