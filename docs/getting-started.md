# Getting started

For developers who want to run TicketLedger and change it.

## What you need

- **JDK 25**
- **Docker**, for the local database, the local mailbox and the integration tests

Gradle comes with the project (`./gradlew`).

## First start

```sh
git clone https://github.com/ankitkr-04/ticket-ledger.git
cd ticket-ledger
cp .env.example .env
```

Fill in four values in `.env`:

| Variable | Value |
|---|---|
| `DB_PASSWORD` | Anything. Docker creates the database with it, and Flyway changes the tables with it. |
| `DB_APP_PASSWORD` | Another one, for example from `openssl rand -hex 32`. The application logs in to the database with it, as a user that may not change tables. |
| `JWT_SECRET` | At least 32 characters, for example from `openssl rand -hex 32` |
| `SECOND_FACTOR_KEY` | 64 characters, from the same command run once more. Keep it: with another key, every authenticator app has to be set up again. |

```sh
docker compose up -d
./gradlew bootRun
```

Flyway creates the tables on the first start, and the application creates the [owner](#1-log-in-as-the-owner). Check that it runs:

```sh
curl localhost:8080/livez
```

Then open **<http://localhost:8080/swagger-ui/index.html>** to see and try every endpoint. Swagger is only on in the `dev` profile. Every mail that the application sends lands in the mailbox at **<http://localhost:8025>** and nowhere else.

## From nothing to a booking

A new database has no cinema. This way needs only the API: you open one as the owner, put a show on sale, and book a seat as a customer. All calls are also in Swagger.

```sh
A=http://localhost:8080/api/v1
J="Content-Type: application/json"
```

### 1. Log in as the owner

The first start creates the owner from `OWNER_EMAIL` and `OWNER_PASSWORD`; the values in `.env.example` are for your own computer only. The answer contains an `accessToken`, which is valid for 15 minutes:

```sh
curl -X POST $A/auth/login -H "$J" \
  -d '{"email": "owner@example.com", "password": "local-demo-owner-4827"}'
OWNER=<accessToken>
```

The work of admins and owners needs an authenticator app as well. Any app for one-time codes will do. The first call sends a code to the mailbox, the second one returns a `secret` that you type into the app, and the third one takes the first code of the app:

```sh
curl -X POST $A/auth/authenticator/code -H "Authorization: Bearer $OWNER"
curl -X POST $A/auth/authenticator -H "Authorization: Bearer $OWNER" -H "$J" \
  -d '{"emailCode": "<code from the mail>"}'
curl -X POST $A/auth/authenticator/confirm -H "Authorization: Bearer $OWNER" -H "$J" \
  -d '{"code": "<code from the app>"}'
```

The recovery codes in the last answer replace the app if you lose it. For the next 5 minutes you may also change something below `/owner/`. If an answer is `SECOND_FACTOR_REQUIRED`, send a new code of the app to `/auth/second-factor` and repeat. All of this is in the [API guide](api.md#authenticator-app).

### 2. Open a cinema

Each answer contains the `id` that a later call needs. The owner has no rights in a theatre without giving them to somebody, here to themselves:

```sh
curl -X POST $A/owner/theaters -H "Authorization: Bearer $OWNER" -H "$J" \
  -d '{"name": "Riverside", "city": "Pune", "timeZone": "Asia/Kolkata"}'
THEATER=<id>
curl $A/me -H "Authorization: Bearer $OWNER"
OWNER_ID=<id>
curl -X PUT $A/owner/theaters/$THEATER/admins/$OWNER_ID -H "Authorization: Bearer $OWNER"
```

A seat type, a screen, and the seats in it. `type` is the position in `seatTypes`:

```sh
curl -X POST $A/admin/theaters/$THEATER/seat-types -H "Authorization: Bearer $OWNER" -H "$J" \
  -d '{"name": "Premium"}'
TYPE=<id>
curl -X POST $A/admin/theaters/$THEATER/screens -H "Authorization: Bearer $OWNER" -H "$J" \
  -d '{"name": "Screen 1"}'
SCREEN=<id>
curl -X PUT $A/admin/screens/$SCREEN/seat-plan -H "Authorization: Bearer $OWNER" -H "$J" \
  -d '{"version": 0, "seatTypes": [{"id": "'$TYPE'"}],
       "rows": [{"name": "F", "y": 0, "seats": [{"number": 11, "x": 11, "type": 0}, {"number": 12, "x": 12, "type": 0}]}]}'
```

The price list. Read it first, because a change needs its `version`:

```sh
curl $A/admin/theaters/$THEATER/prices -H "Authorization: Bearer $OWNER"
VERSION=<version>
curl -X PUT $A/admin/theaters/$THEATER/prices -H "Authorization: Bearer $OWNER" -H "$J" \
  -d '{"version": '$VERSION', "lines": [{"seatTypeId": "'$TYPE'", "price": {"amount": "250.00", "currency": "INR"}}]}'
```

### 3. Put a show on sale

Choose a start in the coming year, with seconds and an offset. The show is a draft until its status is `ACTIVE`:

```sh
START=<for example 2027-01-10T18:30:00+05:30>
curl -X POST $A/admin/movies -H "Authorization: Bearer $OWNER" -H "$J" \
  -d '{"title": "The Last Lighthouse", "durationMinutes": 118}'
MOVIE=<id>
curl -X POST $A/admin/screens/$SCREEN/showtimes -H "Authorization: Bearer $OWNER" -H "$J" \
  -d '{"movieId": "'$MOVIE'", "language": "English", "format": "TWO_D", "startTimes": ["'$START'"]}'
SHOW=<id of the first item>
curl -X PATCH $A/admin/showtimes/$SHOW/status -H "Authorization: Bearer $OWNER" -H "$J" \
  -H "Idempotency-Key: $(uuidgen)" -d '{"status": "ACTIVE"}'
```

Everybody can see it now, without a token:

```sh
curl "$A/showtimes?city=pune"
curl $A/showtimes/$SHOW/seats
```

### 4. Book as a customer

Create an account. The answer contains a `registrationId`:

```sh
curl -X POST $A/auth/register -H "$J" \
  -d '{"email": "me@example.com", "password": "blue-tram-sings-softly"}'
```

A password needs at least 15 characters and may not be on the public list of leaked ones. Open the mailbox, read the code, and confirm the account. The answer contains an `accessToken`:

```sh
curl -X POST $A/auth/register/confirm -H "$J" \
  -d '{"registrationId": "<registrationId>", "code": "<code>"}'
TOKEN=<accessToken>
```

Hold a seat with it. `expected` is what you have seen, so nobody pays another price than that:

```sh
curl -X POST $A/bookings -H "Authorization: Bearer $TOKEN" -H "$J" \
  -H "Idempotency-Key: $(uuidgen)" \
  -d '{"showtimeId": "'$SHOW'", "seats": ["F12"],
       "expected": {"total": {"amount": "250.00", "currency": "INR"}, "startTime": "'$START'"}}'
BOOKING=<bookingId>
curl $A/showtimes/$SHOW/seats/taken
```

Send the booking again and you get `409 UNPAID_BOOKING_EXISTS`, because `uuidgen` made a new key, and a customer has only one unpaid booking in a show. After 10 minutes a job releases the seat. `POST $A/bookings/$BOOKING/cancel` does it at once.

### 5. Pay for it in Stripe's test mode

There is no frontend yet, so the [Stripe CLI](https://docs.stripe.com/stripe-cli) plays the customer. It also brings Stripe's messages to your computer, so you need no public address.

1. Run `stripe login` and choose a sandbox. Put its test key into `.env` as `STRIPE_SECRET_KEY`.
2. Start this and leave it running. It prints a secret, which stays the same: put it into `.env` as `STRIPE_WEBHOOK_SECRET`, then start the application again.

   ```sh
   stripe listen --latest \
     --events=payment_intent.succeeded,payment_intent.payment_failed,refund.created,refund.updated,refund.failed,charge.dispute.created,charge.dispute.updated,charge.dispute.closed,charge.dispute.funds_withdrawn,charge.dispute.funds_reinstated \
     --forward-to localhost:8080/api/v1/webhooks/stripe
   ```

3. Hold a seat as above and open the payment. The part of `clientSecret` before `_secret_` is the ID of the payment at Stripe.

   ```sh
   curl -X POST $A/bookings/$BOOKING/payment -H "Authorization: Bearer $TOKEN"
   stripe payment_intents confirm <pi_...> --payment-method pm_card_visa
   ```

The booking is now `CONFIRMED`: read it with `GET $A/bookings/$BOOKING`. The mail about the ticket is in the mailbox. `GET $A/bookings/$BOOKING/tickets` has the code of each seat, and an admin lets somebody in with it from one hour before the start: `POST $A/admin/theaters/$THEATER/check-ins` with `{"code": "..."}`. The same `cancel` as above now pays the money back, because the show is more than 3 hours away; read the booking again to see `REFUNDED`. `pm_card_chargeDeclinedInsufficientFunds` is declined, and the refund of a payment with `pm_card_refundFail` fails after about two minutes. `pm_card_createDispute` is paid and then disputed at the bank: the owner gets an alert, and `GET $A/owner/disputes` lists it.

Stripe refuses very small amounts, about 0.50 USD for an account that is paid out in USD. That is why no price can be below 50.00 INR. If your account needs more, raise `ticketledger.payment.minimum-amount`.

## If it does not start

| Message | Cause |
|---|---|
| `must have at least 32 characters. Set JWT_SECRET` | The secret in `.env` is missing or too short |
| `must have 64 hexadecimal characters. Set SECOND_FACTOR_KEY` | The key in `.env` is missing or has another form |
| `OWNER_EMAIL or OWNER_PASSWORD cannot be used` | They have to follow the same rules as every new account |
| `MAIL_DELIVERY=real needs all of MAIL_HOST` | Only a real mail service needs these values. On your computer, use `local`. |
| `Set DB_PASSWORD in .env`, or `Set DB_APP_PASSWORD` | This password is missing in `.env` |
| `The database has no user ticketledger_app` | The database is older than this user. Run `docker compose up -d --wait`, and then `docker compose exec postgres /docker-entrypoint-initdb.d/application-user.sh`. Your data stay. |
| `password authentication failed` | A password in `.env` changed after the first start. For `DB_APP_PASSWORD`, run the two commands of the row above. `DB_PASSWORD` only counts when Docker creates the volume. |
| `Some active accounts have emails that differ only in upper and lower case` | From migration V14, which has changed nothing yet. Keep one account of each group, change the email of the others or delete them, and start again. |
| `Port 5432 is already allocated` | Another PostgreSQL is running. Set `DB_PORT` in `.env` to a free port. |

## Commands

| Command | What it does |
|---|---|
| `./gradlew bootRun` | Starts the application with the `dev` profile |
| `./gradlew compileTestJava spotlessCheck` | Quick check: compiler, Error Prone, NullAway, formatting |
| `./gradlew test` | All tests. Needs Docker. |
| `./gradlew check` | Everything above |
| `./gradlew lockSwitch` | After a change of locks: takes one lock after the other out of the SQL and shows whether a test notices. About 8 minutes, not part of `check`. |
| `./gradlew spotlessApply` | Formats Java, SQL, YAML, Gradle and Markdown |
| `./gradlew dependencyUpdates` | Lists newer library versions |

Turn on the Git hook once per clone. It formats what you commit and stops files that can hold secrets:

```sh
git config core.hooksPath .githooks
```

## Where things are

```
src/main/java/com/ticketledger
├── api/              one interface per area: routes and API documentation, beside it the thin controller
├── dto/              requests and responses
├── service/          the rules
│   ├── login/        register, log in, sessions, passwords, codes by mail, limits
│   ├── rights/       admins, invitations, who may do what, the logs of admins and of security
│   ├── booking/      create, cancel, expire, tickets and entry, who owns a seat
│   ├── payment/      open a payment, each try to pay, messages from Stripe, late money
│   ├── account/      read and change the own account, change the email, delete the account, the proof for it, block a customer
│   ├── cinema/       theatres, seat plans, prices, movies, shows, and what customers see of them
│   ├── refund/       refunds that an admin asks for, pay money back, keep track of it, settle it by hand
│   ├── dispute/      customers who ask their bank for the money, and who has it now
│   ├── report/       what admins and the owner read: bookings, refunds, the log
│   ├── scheduler/    background jobs
│   ├── mail/         keep mails in a table and send them
│   ├── notification/ the texts of the mails
│   ├── secondfactor/ authenticator apps and recovery codes
│   ├── google/       sign in with Google
│   └── gateway/      calls to Stripe, and reading its messages (webhooks)
├── domain/           entities, repositories, states, events
├── security/         filter chains, tokens, passwords
├── config/           typed settings in properties/, one record per topic; also database, jobs and web
├── exception/        ErrorCode, ApplicationException and their handler
└── filter/ aspect/   request ID, size of a request, business metrics
```

`api`, `dto` and the tests in `integration` have the same topics as subfolders: `login`, `account`, `rights`, `cinema`, `show`, `booking`, `payment`, `refund`. Entities, repositories and enums stay together in `domain/`, because most of them belong to several topics. The services for shows are in `service/cinema`, because they share the rules for prices.

To follow one request from start to end, read `BookingApi`, `BookingController`, `BookingCreationService` in this order.

## How the code is written

**Errors.** Throw `ApplicationException` with an `ErrorCode`. The code holds the HTTP status and the text for the client. Details for the log go into the second argument; they never reach the client.

**Settings.** Add them to a record in the package `config.properties` with a validation rule. A wrong value then stops the start instead of failing at night. Times are `Duration` values such as `15m`, except Hikari's own settings, which are plain milliseconds.

**Nulls.** Everything is non-null unless it is marked `@Nullable`. NullAway stops the build otherwise.

**Database changes.** Add a new file in `src/main/resources/db/migration`. Never edit one that was applied, not even a comment: Flyway compares checksums. Hibernate only checks that the entities match the tables; it never changes them.

**New endpoint.** Put route and documentation into the interface in the folder of its topic in `api/`, list its errors with `@ApiError`, and implement it in the controller beside it. A new path needs a token unless you add it to `SecurityConfig`: `PUBLIC_TO_READ` opens a path for GET and HEAD, `PUBLIC_PATHS` for every method. Below `/admin/` and `/owner/` it also needs the role and an authenticator app. Below `/owner/` each change needs a code of the last 5 minutes; below `/admin/` you have to add that rule for a dangerous endpoint. An endpoint about one theatre asks `AdminAuthorizationService` for the right there. Add each new route to `RouteTable`, with who may call it and which right it needs, and an example body to `RouteCalls`; `RouteTableIntegrationTest` fails until then.

**Mails.** Write them with `AccountMails` or `NotificationService`, inside the transaction of the change. Never call a mail server there. A text with a code in it goes through `SecretTexts`, so that the code is never stored.

**Theatres, screens, movies, seat types, shows.** Deleting only sets `deleted_at`, and nothing filters those rows for you. A query that shows or sells leaves them out; one about money must still find them.

**Seats, bookings, payments.** Keep the [lock order](booking-lifecycle.md#lock-order), and add a test that fails without your change.

## Tests

Integration tests carry `@IntegrationTest`. It starts the whole application on a random port with a real PostgreSQL and a real mailbox in Docker, and Stripe replaced by a mock. Google and the list of leaked passwords have local stand-ins, so no test needs the internet. You do not start or configure a database for them:

- [Testcontainers](https://testcontainers.com) starts the containers and removes them afterwards. It never touches your development database.
- The image is read from `docker-compose.yaml`, so tests and development always use the same versions of PostgreSQL and the mailbox.
- All test classes share one application and its containers. A class that adds its own mock or property starts a second application, which costs about 20 seconds.

GitHub runs `./gradlew check` after each push that changes more than documents. If it fails, the run keeps the test report for 7 days.

An in-memory database such as H2 is not used, because it does not lock rows like PostgreSQL. The tests would pass and prove nothing.
