# Database

For developers who write queries or migrations. The exact columns are in [the migrations](../src/main/resources/db/migration); this page explains what they do not say.

PostgreSQL 19. Flyway owns the schema, Hibernate only checks it (`ddl-auto: validate`). The extension `btree_gist` is needed for one constraint, so the user of Flyway must be allowed to create it; the owner of the database is.

Two users log in. Flyway uses the owner of the tables (`DB_USER`). The application uses `DB_APP_USER`, which may read, insert, update and delete rows, but not empty, change or create tables, nor read the history of Flyway. `ApplicationRights` gives exactly these rights after each migration, so a new table needs nothing ([why](decisions/021_the_application_has_few_rights_in_the_database.md)).

## Tables

```mermaid
erDiagram
    users ||--o{ sessions : "logs in with"
    sessions ||--o{ refresh_tokens : has
    users ||--o| authenticators : "proves with"
    users ||--o{ recovery_codes : "proves without a phone"
    users ||--o{ external_logins : "logs in through"
    users ||--o{ one_time_codes : "gets by mail"
    one_time_codes ||--o| registrations : confirms
    one_time_codes ||--o| external_login_requests : confirms
    users ||--o{ idempotency_keys : sent
    users ||--o{ bookings : makes
    users ||--o{ admin_theater_access : "is granted"
    theaters ||--o{ admin_theater_access : "is managed through"
    admin_invitations ||--o{ admin_invitation_theaters : names
    theaters ||--o{ admin_invitation_theaters : "is offered in"
    theaters ||--o{ screens : has
    screens ||--o{ showtimes : shows
    movies ||--o{ showtimes : "is shown in"
    showtimes ||--o{ seats : sells
    theaters ||--o{ seat_types : has
    screens ||--o{ screen_seats : "is planned with"
    seat_types ||--o{ screen_seats : "is the kind of"
    seat_types ||--o{ seats : "is the kind of"
    theaters ||--o{ price_list_lines : charges
    seat_types ||--o{ price_list_lines : "is priced by"
    showtimes ||--o{ showtime_prices : costs
    seat_types ||--o{ showtime_prices : "is priced by"
    bookings ||--o{ booking_seats : contains
    seats ||--o{ booking_seats : "is part of"
    bookings ||--o{ payments : "is paid by"
    bookings ||--o{ refunds : "is paid back by"
    payments ||--o{ refunds : "is paid back by"
    theaters ||--o{ refunds : lists
    payments ||--o{ payment_attempts : "is tried by"
    payments ||--o{ disputes : "is disputed in"
    bookings ||--o{ admin_audit_log : "is named in"
```

| Table | What to know |
|---|---|
| `theaters` | `time_zone` is a region such as `Asia/Kolkata` and decides on which weekday a show begins. `break_minutes`, `max_seats_per_customer` and `cancel_before` are empty as long as the setting of the platform counts. |
| `seat_types` | Kinds of seats of one theatre. The price is not here. |
| `screen_seats` | The seat plan of a room. `x` and `y` are places in the picture. |
| `price_list_lines` | What a theatre charges. An empty `movie_id`, `screen_id` or `weekdays` means all. |
| `showtimes` | `free_at` is the end and the break, so the next show may begin then. `hold_minutes` is empty as long as the setting counts. `cancelled_at` and `cancel_reason` are there exactly when the show is `CANCELLED`. The reason is one of four values, and customers read our sentence for it. `cancel_note` is what the admin wrote, or the whole reason of a show from before V31; it must never reach a customer. |
| `seats` | One row per seat **per showtime**, copied from `screen_seats` when the show is created. This is the row that gets locked. |
| `showtime_prices` | What a seat type costs in one show, taken from the price list when the show is created. New holds read it from here. |
| `bookings` | Never deleted. `locked_until` is the end of the hold. With `REFUND_INITIATED`, `system_cancellation_reason` means that the customer was told that the show is cancelled. |
| `booking_seats` | `price_at_booking` keeps what the customer was told. A seat can appear in several bookings over time, but only one row has no `released_at`: that booking has the seat. `ticket_code` opens the door for this seat; whether it is valid says the status of the booking. It is a secret, so no query for a report should read it. `checked_in_at` and `checked_in_by` say when somebody came in, and which admin was at the door. |
| `payments` | The row with `attempt_number` 1 is the payment that we open for the booking. Each higher one is another charge for the same booking, which is paid back. `opened_at` is when the customer first opened it. `status` `FAILED` can still become `SUCCESS`; only `closed_at` ends that. `known_refunds` lists the refunds at the provider that we have counted or told a person about. |
| `disputes` | One row for each time that a customer asks the bank for the money back; a payment can have several. `amount` and `currency` can differ from the payment. `payment_id` is empty if the provider has not named a payment of ours. |
| `payment_attempts` | One row for each time that a customer tried to pay: the provider's code, and whose fault it was. No card and no customer data. |
| `refunds` | One row for each time that we owe a customer money, and the to-do list of the refund job. `request_key` is the key of the admin, `provider_idempotency_key` the one for Stripe. `kind` says why we pay back. The four `settled_...` columns are filled only if a person has closed it by hand. `left_to_pay` is what is still owed while it needs a person. `paid_by_hand` and `through_bank` say how much of it did not come from the provider; what came through the bank is owed again if the dispute is won. `theater_id` is the theatre of the show, kept here so that its list of refunds does not read all its bookings. `look_again_at` is when we ask the provider whether it is still paid. |
| `webhook_events` | One row for each message of a payment provider that is done, saved together with what it changed. `reference` is the payment, refund or dispute at the provider. The message itself is not kept. Deleted 90 days after it came. |
| `idempotency_keys` | The ID is the key that the client sent. `request_hash` tells a repeat from a different request. Deleted after 24 hours. |
| `users` | `disabled_at` stops a user from logging in and ends every use of a session. `disabled_reason` is what the owner wrote about it. A deleted user keeps the row, with name and email, because bookings point to it. `email_verified_at` says when the email was confirmed; without it nobody can log in. `password_hash` is empty for an account that only uses Google. `rights_ended_at`: invitations that are not newer do not work for this person. |
| `sessions` | One login on one device. `expires_at` never moves. `revoked_at` and `end_reason` say when and why it ended early. `device` is what the client calls itself. Deleted 30 days after its end, except the newest one of each user. `second_factor_at` is when a code of the app was last shown, and `half_open` a login that still waits for one. |
| `refresh_tokens` | Only a SHA-256 hash of the token. `used_at` is set when it is exchanged. If it comes again while the session is open, it counts as stolen. |
| `one_time_codes` | One row for each time that somebody asks for a code by mail, also for an email without an account. Only a hash that needs the key of the application. Deleted after a day. |
| `registrations` | What somebody typed who has not confirmed the email yet. The user is created with the right code. |
| `external_logins` | An account at Google that opens an account here. `subject` is the ID there, never the email. |
| `external_login_requests`, `google_nonces` | Logins with Google that are not finished |
| `authenticators` | The app of a user, at most one. `secret` is encrypted and tied to the user. `last_step` makes each code work once. |
| `authenticator_setups` | A new app that has not shown a code yet. The old one works until then. |
| `recovery_codes` | Hashes of the ten codes that replace the app |
| `login_attempts` | Counters of wrong passwords and codes, and of mails that somebody asked for. The key is a hash of the email, the address or the user ID. |
| `security_events` | Who changed rights, and what looks like an attack. Rows are only added, together with the change. Never an email, code, password or address. |
| `mails` | One row for each mail, saved with the change that it tells about. `body` is empty if the text holds a code; `secret_id` then says which one. Deleted 30 days after it was sent, or after one day if it was about a code. |
| `admin_theater_access` | Which admin manages which theatre. Taken away by setting `revoked_at`, so the history stays. |
| `admin_invitations`, `admin_invitation_theaters` | How a customer becomes an admin, and where. Only a hash of the code. |
| `admin_audit_log` | What admins and the system did. An entry is saved together with the change that it describes. `details` has the state before and after. |
| `shedlock` | Lets one server at a time run a job. |

## Rules that the database enforces

These hold even if the Java code has a bug:

| Rule | How |
|---|---|
| Two showtimes on one screen cannot overlap, the break included | Exclusion constraint `no_screen_overlap`, from `start_time` to `free_at`. Cancelled and deleted shows do not count |
| A customer has one unpaid booking in a show | Unique index `uq_bookings_one_hold` on bookings that are `HELD` |
| A seat has one owner | Unique index `uq_booking_seats_owner` on rows without `released_at` |
| A ticket code exists once | Unique index `uq_booking_seats_ticket_code` |
| An entry has a time and an admin, or neither | Check constraint `chk_booking_seat_checked_in` |
| Only a blocked user has a reason for it | Check constraint `chk_user_disabled_reason` |
| A seat exists once per showtime and once per seat plan | Unique on row and number; in the plan also on the place |
| A seat name can be read in one way | Check constraints: one or two capital letters, then 1 to 999 |
| A seat type has one price in a show | Unique on showtime and seat type |
| A payment at a provider belongs to one row | Unique on `payments.provider` and `provider_transaction_id` |
| A try to pay is stored once | Unique on `payment_attempts.provider` and `provider_attempt_id` |
| A dispute is stored once | Unique on `disputes.provider` and `provider_dispute_id` |
| A payment is paid back once | Unique index `uq_refunds_payment` on refunds that were not refused |
| A refund settled by hand says who, when and how | Check constraint `chk_refund_settled`. One that was paid at the provider also needs its reference |
| A cancelled show has a time and a reason, any other show has none | Check constraint `chk_showtime_cancelled` |
| A message of a payment provider is worked on once | Unique on `webhook_events.provider` and `event_id` |
| One admin action per idempotency key | Unique on `admin_audit_log.idempotency_key` |
| One active account per email, in upper or lower case | Unique index on `lower(email)` that ignores deleted users. Search with `lower(email)` too, or the index is not used. |
| An admin has one active access per theatre | Unique index `uq_admin_theater_active` on rows without `revoked_at` |
| An account at Google opens one account here | Unique on `external_logins.provider` and `subject` |
| No code for a registration if the email has an account, and none for a new password if it has none | Check constraint `chk_code_reader` |
| A price, a payment and a refund are more than zero | Check constraints |
| An audit entry names what it is about | Check constraint: booking, showtime, theatre or movie |

## Conventions

- **IDs** are UUIDv7, made by the application. They grow with time, so new rows land together in the index. One consequence: an ID reveals when a row was created.
- **Deleting:** users, theatres, screens, movies, seat types and showtimes get a `deleted_at`. Only `User` hides those rows by itself, with `@SQLRestriction`. For all others the query decides: one that shows or sells leaves them out, and one about money or an old ticket must find them. Bookings and payments are never deleted, and audit entries only if [a setting](operations.md#configuration) says so.
- **Times** are `TIMESTAMPTZ`. Only `shedlock` differs, because its library asks for it.
- **Money** is `DECIMAL(10,2)` with a currency next to it. A row without a currency is refused.
- **States** are PostgreSQL enums, except in `showtimes.format`, `refunds`, `disputes`, `webhook_events`, `payment_attempts`, `admin_audit_log` and the tables about accounts, access and mails, which use text. Compare the enums with string literals in JPQL (`b.status = 'HELD'`); an enum constant there fails at runtime.
- **`version`** columns detect two updates of the same row at once. They are the second line of defence behind the locks.

## Adding a migration

1. Create `V<next number>__<what_it_does>.sql`. Never change an applied file.
2. A new enum value cannot be used in the transaction that adds it. Add it in one migration and use it in the next.
3. Change the entity in the same commit. The application refuses to start if the two do not match.

V23 [deleted data](operations.md#updating-a-database). `CinemaMigrationIntegrationTest` runs it on a filled database.

Users that the migrations create: V3 adds the *system* user that signs automatic audit entries. It cannot sign in: V14 disabled it, and its password hash is not a hash. V6 added an *owner* account whose password hash is public, so V16 disabled it. The real one comes from [the configuration](operations.md#before-the-first-deployment).
