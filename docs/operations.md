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
| `JWT_SECRET` | yes | At least 32 characters. Changing it ends all access tokens; refresh tokens stay valid. |
| `STRIPE_SECRET_KEY` | yes | Starts with `sk_` or `rk_` |
| `STRIPE_WEBHOOK_SECRET` | yes | Starts with `whsec_` |
| `ADMIN_ALERT_EMAIL` | yes | Gets alerts that belong to no particular admin |
| `CORS_ALLOWED_ORIGINS` | no | Websites that may call the API, separated by commas. Empty means none. |
| `JWT_ACCESS_TOKEN_TTL` | no | Default `15m` |
| `JWT_REFRESH_TOKEN_TTL` | no | Default `7d` |

Business settings such as hold time, base price and currency are in [application.yaml](../src/main/resources/application.yaml) under `ticketledger`. Spring lets you override each one, for example with `TICKETLEDGER_BOOKING_HOLDDURATION=10m`.

`./gradlew bootJar` builds `build/libs/*.jar`. Flyway updates the database at the start. Several servers can run side by side. Each uses up to 20 database connections, so PostgreSQL's `max_connections` must fit.

At Stripe, send `payment_intent.succeeded` and `payment_intent.payment_failed` to `/api/v1/webhooks/payment`. Set the endpoint's API version to the one of the `stripe-java` library in use; events of another version may not be readable.

## Background jobs

| Job | Every | Does |
|---|---|---|
| `BookingCleanupScheduler` | minute | Releases holds that ran out more than 30 seconds ago, after asking Stripe where possible |
| `AdminReconciliationScheduler` | minute | Finishes admin refunds that have been open for more than a minute, 50 at most |

Each runs on one server at a time and may safely run twice. Expired idempotency keys and refresh tokens are not deleted yet, so these two tables grow.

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
| `async.execution.failure` | `method`, `exception` | An email or another task after the commit failed |

`theater_id` is `global` if the theatre is not known. A booking that needed retries counts once.

Also watch `hikaricp.connections.pending`. If it stays above zero, requests wait for a database connection, and virtual threads do not help against that.

To find a request, search the log for the `X-Request-ID` that the client got. Refused and failed requests are logged with it.

## Things a person has to do

### Who is still owed money

```sql
SELECT b.id, b.status, p.id AS payment_id, p.amount, p.currency, p.provider_transaction_id
FROM bookings b
JOIN payments p ON p.booking_id = b.id
WHERE b.status IN ('REFUND_REQUIRED_MANUAL', 'REFUND_FAILED')
   OR (b.status = 'SYSTEM_CANCELLED' AND p.status = 'SUCCESS'
       AND p.updated_at < now() - INTERVAL '10 minutes');
```

Look up `provider_transaction_id` in Stripe's dashboard first: the refund may have worked without our knowing. Refund it there if it did not. The reason for a failure is in `admin_audit_log.reason`.

The last condition finds customers whose automatic refund never started because the server stopped. Run this query regularly until the [roadmap](roadmap.md#known-gaps) closes that gap.

### Give an admin a theatre

There is no endpoint for this yet:

```sql
INSERT INTO admin_theater_access (user_id, theater_id) VALUES ('<user>', '<theatre>');
```

To take it away, set `revoked_at = now()` on that row.

### Bookings that stay HELD

If a hold is more than five minutes over and still `HELD`, look for `Cleanup failed for booking` in the log. If nothing is there, check in the table `shedlock` which server has the job.
