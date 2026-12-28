# Roadmap

What is not built yet, and what is known to be wrong. The designs behind it were written before the code; check them against the [current pages](README.md) before you build.

## Next features

| | Feature | Design |
|---|---|---|
| 1 | <a id="1-pay-for-a-booking"></a>**Open the payment at Stripe** when a booking is created, store its ID and return `clientSecret`. Until then nobody can pay. | [Flow A](architecture/003_sequence_flows.md#flow-a-reserve-seats-the-initiation) |
| 2 | Read a booking, and list my bookings | [Flow C](architecture/003_sequence_flows.md#flow-c-user-redirect-db-only-status), [API](architecture/005_api_contracts.md#4-get-booking-details) |
| 3 | Browse showtimes and free seats | [API](architecture/005_api_contracts.md#6-get-available-seats) |
| 4 | Admins create theatres, screens and showtimes | [API](architecture/008_admin_api_contracts.md) |
| 5 | Try a payment again after it failed | [Flow A.1](architecture/003_sequence_flows.md#flow-a1-retry-payment-the-retry) |
| 6 | Customers cancel a booking | [Flow E](architecture/003_sequence_flows.md#flow-e-user-cancellation-the-refund) |
| 7 | Close showtimes that are over | [Flow F](architecture/003_sequence_flows.md#flow-f-showtime-expiry-the-gatekeeper) |

Also missing: real email, email verification, tracing, a load test, continuous integration.

## Known gaps

**Money and seats**

- A refund that was paid in another way than through Stripe can only be [closed in the database](operations.md#who-is-still-owed-money).
- An admin who gets `202` for a refund can follow it only by repeating the request. There is no address to read it from yet.

**Security**

- Anybody can register with the role `ADMIN`, though without access to a theatre.
- Migration V6 creates an owner account whose password hash is public in this repository.
- Login attempts are not limited.

**Housekeeping**

- Expired idempotency keys and refresh tokens are never deleted.
- Old rows in `webhook_events` are never deleted.
