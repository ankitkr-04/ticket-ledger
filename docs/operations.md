# Operations

For whoever deploys TicketLedger, watches it, or repairs a booking.

## Before the first deployment

This has not run in production yet. Settle these points first:

- [ ] **Change the owner account.** Migration V6 creates `owner@ticketledger.internal` with a password hash that anybody can read in this repository. Set a new hash, or delete the user.
- [ ] **Decide who may become an admin.** Today anybody can register with the role `ADMIN`. Such an admin has no theatre, but should not exist.
- [ ] **Limit login attempts**, for example in the proxy. The application does not.
- [ ] **Terminate TLS** in front of the application.
- [ ] **Go through the [known gaps](roadmap.md#known-gaps).**

## Configuration

Run with `SPRING_PROFILES_ACTIVE=prod`. Without it the `dev` profile is active, which logs SQL with its values and opens Swagger. A missing or wrong value stops the start and names the variable.

| Variable | Required | Meaning |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | yes | `prod` |
| `DB_URL` | or the three below | Full JDBC URL |
| `DB_HOST`, `DB_PORT`, `DB_NAME` | | Default `localhost`, `5432`, `ticketledger` |
| `DB_USER`, `DB_PASSWORD` | yes | |
| `JWT_SECRET` | yes | At least 32 characters. Changing it ends all access tokens; sessions stay open, and clients get a new token with the next refresh. |
| `STRIPE_SECRET_KEY` | yes | Starts with `sk_` or `rk_` |
| `STRIPE_WEBHOOK_SECRET` | yes | Starts with `whsec_` |
| `ADMIN_ALERT_EMAIL` | yes | Gets alerts that belong to no particular admin |
| `CORS_ALLOWED_ORIGINS` | no | Websites that may call the API, separated by commas. Empty means none. |
| `JWT_ACCESS_TOKEN_TTL` | no | Default `15m` |
| `SESSION_CUSTOMER_LIFETIME` | no | Default `30d`. Then a customer has to log in again. |
| `SESSION_CUSTOMER_IDLE_TIME` | no | Default `7d`. The same for a customer who was away for this long. |
| `SESSION_ADMIN_LIFETIME` | no | Default `12h`. The same for the roles `ADMIN` and `OWNER`. |

Settings of refunds are under `ticketledger.refund`: the pauses, and after how long a person is told. Leave `send-for` below 24 hours, because Stripe then forgets the key that protects against paying twice. The time limits for Stripe are `ticketledger.stripe.connect-timeout` (5 seconds) and `read-timeout` (20 seconds).

Settings of payments are under `ticketledger.payment`. `provider` is who gets each new payment; payments from before stay with theirs. The extra time after a hold is `ticketledger.booking.cleanup.extra-time`, 5 minutes at most.

Business settings such as hold time, base price and currency are in [application.yaml](../src/main/resources/application.yaml) under `ticketledger`. Spring lets you override each one, for example with `TICKETLEDGER_BOOKING_HOLDDURATION=8m`. A currency with three decimals, such as KWD, stops the start, because the tables keep two.

`./gradlew bootJar` builds `build/libs/*.jar`. Flyway updates the database at the start. Several servers can run side by side. Each uses up to 20 database connections, so PostgreSQL's `max_connections` must fit.

At Stripe, send only these events to `/api/v1/webhooks/stripe`: `payment_intent.succeeded`, `payment_intent.payment_failed`, `refund.created`, `refund.updated` and `refund.failed`. Without `refund.failed` nobody notices that a refund came back after it had worked. Set the endpoint's API version to the one of the `stripe-java` library in use; events of another version are usually still read, and if not, you get an alert.

Keep some money in the Stripe balance. If it is too low for a refund, the customer waits.

## Background jobs

| Job | Every | Does |
|---|---|---|
| `BookingCleanupScheduler` | minute | Ends holds that ran out more than 30 seconds ago: asks Stripe, closes the payment, releases the seats |
| `PaymentFollowUpScheduler` | minute | Asks about payments that are neither paid nor closed although the hold is over, 50 at most and for about a minute |
| `RefundScheduler` | minute | Works on refunds that are due, 50 at most and for about a minute: asks Stripe how they stand, and sends them again where that is safe |

Each runs on one server at a time and may safely run twice. Expired idempotency keys, sessions that are over, refresh tokens and the rows in `webhook_events` are not deleted yet, so these four tables grow.

## Watching it

| Path | Who | |
|---|---|---|
| `/actuator/health` | Anyone | Also `/liveness` and `/readiness` below it |
| `/actuator/metrics`, `/actuator/prometheus` | Role `OWNER` | With an access token |

Metrics of our own, next to the usual ones of Spring Boot:

| Metric | Tags | Look at it because |
|---|---|---|
| `business.booking.attempt` | `status`, `reason`, `theater_id` | `reason` is the error code. Many `SEAT_ALREADY_BOOKED` are normal in a rush; `INTERNAL_ERROR` never is. |
| `business.booking.attempt.latency` | `status`, `theater_id` | Rises when customers wait for locks |
| `business.refund.open` | `status` | Refunds that customers do not have yet. `needs_person` above zero: [somebody has to act](#who-is-still-owed-money). `open` that keeps growing: Stripe does not answer. Every server reports the same number, so do not add them up. |
| `async.execution.failure` | `method`, `exception` | An email or another task after the commit failed |

`theater_id` is `global` if the theatre is not known. A booking that needed retries counts once.

Also watch `hikaricp.connections.pending`. If it stays above zero, requests wait for a database connection, and virtual threads do not help against that.

To find a request, search the log for the `X-Request-ID` that the client got. Refused and failed requests are logged with it.

## Things a person has to do

### Who is still owed money

```sql
SELECT r.id, r.status, r.kind, r.booking_id, r.amount, r.currency, p.provider_transaction_id, r.last_error, r.created_at
FROM refunds r
JOIN payments p ON p.id = r.payment_id
WHERE r.status IN ('OPEN', 'PENDING', 'NEEDS_PERSON')
ORDER BY r.status, r.created_at;
```

`OPEN` and `PENDING` go on by themselves. `NEEDS_PERSON` waits for you, and an alert was sent to the admin who asked for the refund, or to `ADMIN_ALERT_EMAIL`.

To solve a case:

1. Look up `provider_transaction_id` in Stripe's dashboard. **The refund may have worked without our knowing.**
2. If there is no refund that worked, make one there over the full amount. Stripe tells us, and the refund, the booking and the seats are finished by themselves.
3. If a refund did work there and our row still says `NEEDS_PERSON`, its message was lost. Open the event at Stripe and send it again; Stripe allows this for 15 days. After that, close the case by hand as below, with the name of the refund (`re_...`).
4. If the customer's card cannot take the money, pay in another way. Stripe does not know about that, so close the case by hand. A second charge (`DUPLICATE_PAYMENT`) has a booking that may be a valid ticket, so the statements leave that booking and its seats alone:

```sql
BEGIN;
UPDATE payments SET status = 'REFUNDED', version = version + 1
WHERE id = (SELECT payment_id FROM refunds WHERE id = '<refund>');
UPDATE bookings SET status = 'REFUNDED', version = version + 1
WHERE id = (SELECT booking_id FROM refunds WHERE id = '<refund>' AND kind <> 'DUPLICATE_PAYMENT');
WITH given_back AS (
    UPDATE booking_seats SET released_at = now()
    WHERE released_at IS NULL
      AND booking_id = (SELECT booking_id FROM refunds WHERE id = '<refund>' AND kind <> 'DUPLICATE_PAYMENT')
    RETURNING seat_id
)
UPDATE seats SET status = 'AVAILABLE', version = version + 1 WHERE id IN (SELECT seat_id FROM given_back);
UPDATE refunds SET status = 'SUCCEEDED', provider_refund_id = '<how it was paid>', finished_at = now(), version = version + 1
WHERE id = '<refund>';
COMMIT;
```

A refund that is made in the dashboard for a valid ticket, without a refund here, does not change the booking, but sends an alert. Ask for a refund here as well; it finds the one at Stripe and does not pay again.

Bookings that were already `REFUNDED` before the table `refunds` existed are not checked, because nothing had been released then.

### A message about a payment needs a person

The table `webhook_events` has a row for each message that is done: who sent it, the ID and time of the provider, the payment or refund that it is about (`reference`), and what became of it. The message itself is not stored; open it at the provider with `event_id`.

```sql
SELECT received_at, provider, event_id, type, reference, result
FROM webhook_events
WHERE result = 'NEEDS_PERSON' -- or: reference = 'pi_...'
ORDER BY received_at DESC;
```

| `result` | Meaning |
|---|---|
| `PROCESSED` | Done. How a refund stands is in the table `refunds`. |
| `IGNORED` | It does not concern us. |
| `NEEDS_PERSON` | An alert was sent to `ADMIN_ALERT_EMAIL`. The row stays like this after you have solved the case. |

What to do after each alert:

| Alert | What to do |
|---|---|
| A message from a payment provider cannot be read | Open the event at the provider. **Sending it again does nothing**, because it counts as done. If a payment of ours succeeded, pay it back there or repair the booking by hand. If this happens for every message, set the API version of the endpoint to the one of our library. |
| Somebody has paid, but we do not know this payment | Look at the payment at the provider. Often it belongs to another environment that uses the same account. If nobody gets a ticket for the money, pay it back there. |
| A customer has paid a wrong amount and is owed the money | There is no ticket, and the seats are free. Pay the full amount back in Stripe's dashboard; the case then [closes by itself](#who-is-still-owed-money). Find out why the amount was wrong, because we give it to the provider ourselves. |
| A payment came for a booking that does not wait for one | Compare the booking with the payments of this customer at the provider. If there is no ticket for this money, pay it back there. |

### Payments that never get an answer

```sql
SELECT p.id, p.provider, p.provider_transaction_id, b.locked_until, p.next_check_at
FROM payments p
JOIN bookings b ON b.id = p.booking_id
WHERE p.provider_transaction_id IS NOT NULL AND p.closed_at IS NULL
  AND p.status IN ('PENDING', 'FAILED') AND b.status <> 'HELD'
ORDER BY b.locked_until;
```

These go on by themselves, and the seats are free already. If a row is older than a day, look the payment up at the provider: cancel it there, and the job notices. If the log says `Stripe does not know payment`, check first whether `STRIPE_SECRET_KEY` belongs to the right account and mode.

### Give an admin a theatre

There is no endpoint for this yet:

```sql
INSERT INTO admin_theater_access (user_id, theater_id) VALUES ('<user>', '<theatre>');
```

To take it away, set `revoked_at = now()` on that row.

### Bookings that stay HELD

If a hold is more than ten minutes over and still `HELD`, look for `Cleanup failed for booking` in the log. (`holds wait for the next run` is normal for a few minutes while the provider is slow.) If nothing is there, check in the table `shedlock` which server has the job.
