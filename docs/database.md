# Database

For developers who write queries or migrations. The exact columns are in [the migrations](../src/main/resources/db/migration); this page explains what they do not say.

PostgreSQL 19. Flyway owns the schema, Hibernate only checks it (`ddl-auto: validate`). The extension `btree_gist` is needed for one constraint, so the database user must be allowed to create it.

## Tables

```mermaid
erDiagram
    users ||--o{ sessions : "logs in with"
    sessions ||--o{ refresh_tokens : has
    users ||--o{ idempotency_keys : sent
    users ||--o{ bookings : makes
    users ||--o{ admin_theater_access : "is granted"
    theaters ||--o{ admin_theater_access : "is managed through"
    theaters ||--o{ screens : has
    screens ||--o{ showtimes : shows
    movies ||--o{ showtimes : "is shown in"
    showtimes ||--o{ seats : sells
    seat_tiers ||--o{ seats : prices
    bookings ||--o{ booking_seats : contains
    seats ||--o{ booking_seats : "is part of"
    bookings ||--o{ payments : "is paid by"
    bookings ||--o{ refunds : "is paid back by"
    payments ||--o{ refunds : "is paid back by"
    payments ||--o{ payment_attempts : "is tried by"
    bookings ||--o{ admin_audit_log : "is named in"
```

| Table | What to know |
|---|---|
| `seats` | One row per seat **per showtime**, not per room. This is the row that gets locked. |
| `bookings` | Never deleted. `locked_until` is the end of the hold. |
| `booking_seats` | `price_at_booking` keeps the price of that day. A seat can appear in several bookings over time, but only one row has no `released_at`: that booking has the seat. |
| `payments` | The row with `attempt_number` 1 is the payment that we open for the booking. Each higher one is another charge for the same booking, which is paid back. `opened_at` is when the customer first opened it. `status` `FAILED` can still become `SUCCESS`; only `closed_at` ends that. |
| `payment_attempts` | One row for each time that a customer tried to pay: the provider's code, and whose fault it was. No card and no customer data. |
| `refunds` | One row for each time that we owe a customer money, and the to-do list of the refund job. `request_key` is the key of the admin, `provider_idempotency_key` the one for Stripe. |
| `webhook_events` | One row for each message of a payment provider that is done, saved together with what it changed. `reference` is the payment or refund at the provider. The message itself is not kept. |
| `idempotency_keys` | The ID is the key that the client sent. `request_hash` tells a repeat from a different request. |
| `users` | `disabled_at` stops a user from logging in and ends every use of a session. `email_verified_at` says that the email is confirmed, and nothing else; no code sets it yet. |
| `sessions` | One login on one device. `expires_at` never moves. `revoked_at` and `end_reason` say when and why it ended early. |
| `refresh_tokens` | Only a SHA-256 hash of the token. `used_at` is set when it is exchanged. If it comes again while the session is open, it counts as stolen. |
| `admin_theater_access` | Which admin manages which theatre. Taken away by setting `revoked_at`. |
| `admin_audit_log` | What admins and the system did. An entry is saved together with the change that it describes. |
| `shedlock` | Lets one server at a time run a job. |

## Rules that the database enforces

These hold even if the Java code has a bug:

| Rule | How |
|---|---|
| Two showtimes on one screen cannot overlap | Exclusion constraint `no_screen_overlap` |
| A seat has one owner | Unique index `uq_booking_seats_owner` on rows without `released_at` |
| A seat exists once per showtime | Unique on showtime, row and number |
| A payment at a provider belongs to one row | Unique on `payments.provider` and `provider_transaction_id` |
| A try to pay is stored once | Unique on `payment_attempts.provider` and `provider_attempt_id` |
| A payment is paid back once | Unique index `uq_refunds_payment` on refunds that were not refused |
| A message of a payment provider is worked on once | Unique on `webhook_events.provider` and `event_id` |
| One admin action per idempotency key | Unique on `admin_audit_log.idempotency_key` |
| One active account per email, in upper or lower case | Unique index on `lower(email)` that ignores deleted users. Search with `lower(email)` too, or the index is not used. |
| A payment and a refund are more than zero | Check constraints |
| An audit entry names what it is about | Check constraint: booking, showtime or theatre |

## Conventions

- **IDs** are UUIDv7, made by the application. They grow with time, so new rows land together in the index. One consequence: an ID reveals when a row was created.
- **Deleting:** users, theatres, screens, movies, seat tiers and showtimes get a `deleted_at`. Entities hide those rows with `@SQLRestriction`. Bookings, payments and audit entries are never deleted.
- **Times** are `TIMESTAMPTZ`. Only `shedlock` differs, because its library asks for it.
- **Money** is `DECIMAL(10,2)` with a currency next to it. The default currency in the table is USD, but the application always writes its own (INR).
- **States** are PostgreSQL enums, except in `refunds`, `webhook_events`, `payment_attempts` and `admin_audit_log`, which use text. Compare the enums with string literals in JPQL (`b.status = 'HELD'`); an enum constant there fails at runtime.
- **`version`** columns detect two updates of the same row at once. They are the second line of defence behind the locks.

## Adding a migration

1. Create `V<next number>__<what_it_does>.sql`. Never change an applied file.
2. A new enum value cannot be used in the transaction that adds it. Add it in one migration and use it in the next.
3. Change the entity in the same commit. The application refuses to start if the two do not match.

Users that the migrations create: V3 adds the *system* user that signs automatic audit entries. It cannot sign in: V14 disabled it, and its password hash is not a hash. V6 adds an *owner* account, see [operations](operations.md#before-the-first-deployment).
