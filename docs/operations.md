# Operations

For whoever deploys TicketLedger, watches it, or repairs a booking.

## Before the first deployment

This has not run in production yet. Settle these points first:

- [ ] **Create the owner.** Set `OWNER_EMAIL` and `OWNER_PASSWORD` for the first start, with a password of your own: the one in `.env.example` is public. Remove both variables afterwards, and [connect an authenticator app](getting-started.md#1-log-in-as-the-owner) at once. Set-up needs a code by mail, so the mail service has to work.
- [ ] **Keep `SECOND_FACTOR_KEY` in a safe place**, apart from the database. Whoever has both can read the secrets of the authenticator apps. If it is lost, everybody has to set up the app again.
- [ ] **Prove your domain to the mail service**, with the DNS records that it asks for, and read the mailbox behind `MAIL_SUPPORT`.
- [ ] **Behind a proxy:** set `SERVER_REQUEST_HEADER_FORWARDED_STRATEGY=web-server`, and let only the proxy, at a private address, reach the application. Without the setting, all users share the address of the proxy, and [one of them can pause the logins of all](api.md#too-many-attempts). If others can reach the application, they can invent an address for each try.
- [ ] **Close the port of the metrics** to everybody but your monitoring. It asks for no login.
- [ ] **Terminate TLS** in front of the application.
- [ ] **Make the [user of the application](#the-two-users-of-the-database)** in the database, and give a stop [a minute](#configuration).
- [ ] **Go through the [known gaps](roadmap.md#known-gaps).**

## Configuration

Run with `SPRING_PROFILES_ACTIVE=prod`. Without it the `dev` profile is active, which logs SQL, opens Swagger and keeps all mails in a local mailbox. A missing or wrong value stops the start and names the variable.

| Variable | Required | Meaning |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | yes | `prod` |
| `DB_URL` | or the three below | Full JDBC URL, without `options` in it. With a user in it, the application does not start. |
| `DB_HOST`, `DB_PORT`, `DB_NAME` | | Default `localhost`, `5432`, `ticketledger` |
| `DB_USER`, `DB_PASSWORD` | yes | Owner of the database and its tables. Only Flyway uses it, at the start. It does not have to be a superuser. |
| `DB_APP_USER`, `DB_APP_PASSWORD` | the password | The [user of the application](#the-two-users-of-the-database). Default of the name: `ticketledger_app` |
| `JWT_SECRET` | yes | At least 32 characters. Changing it ends all access tokens; sessions stay open, and clients get a new token with the next refresh. Codes that were sent by mail stop working. |
| `SECOND_FACTOR_KEY` | yes | 64 hexadecimal characters, from `openssl rand -hex 32`. Encrypts the secrets of the authenticator apps, so it can never change without everybody setting up the app again. |
| `STRIPE_SECRET_KEY` | yes | Starts with `sk_` or `rk_` |
| `STRIPE_WEBHOOK_SECRET` | yes | Starts with `whsec_` |
| `ADMIN_ALERT_EMAIL` | yes | Gets alerts that belong to no particular admin, or whose admin is gone, such as a refused refund. A mailbox that somebody reads. |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD` | yes | SMTP server of a mail service. The connection has to use STARTTLS, mostly on port 587. |
| `MAIL_FROM`, `MAIL_SUPPORT` | yes | Sender of every mail, such as `TicketLedger <no-reply@example.com>`, and the mailbox that gets the answers |
| `MAIL_DELIVERY` | no | Default `real` with the profile `prod`, otherwise `local`: into Mailpit on port 1025 of the same computer |
| `OWNER_EMAIL`, `OWNER_PASSWORD` | first start | Only read while there is no active owner. If the email already has an account, no owner is created, and the log says so. |
| `GOOGLE_CLIENT_ID` | no | Lets people sign in with Google. From the Google Cloud console, a client of the type "Web application" with your website as authorised JavaScript origin. A client secret is not needed. |
| `LEAKED_PASSWORDS_ENABLED` | no | Default `true`. Looks new passwords up in the list of Have I Been Pwned, and every password again at a login, at most once in 30 days. The server must reach `api.pwnedpasswords.com`. |
| `CORS_ALLOWED_ORIGINS` | no | Websites that may call the API, separated by commas. Empty means none. |
| `JWT_ACCESS_TOKEN_TTL` | no | Default `15m` |
| `SESSION_CUSTOMER_LIFETIME` | no | Default `30d`. Then a customer has to log in again. |
| `SESSION_CUSTOMER_IDLE_TIME` | no | Default `7d`. The same for a customer who was away for this long. |
| `SESSION_ADMIN_LIFETIME` | no | Default `12h`. The same for the roles `ADMIN` and `OWNER`. |
| `MANAGEMENT_PORT` | no | Default `8081`. Port of the metrics. Must differ from the port of the API. |
| `MANAGEMENT_ADDRESS` | no | Default `127.0.0.1`, so only the same computer reaches the metrics. In a container, set the address that the monitoring uses. |

Settings of refunds are under `ticketledger.refund`: the pauses, after how long a person is told, and when we ask once more about a refund that worked (`look-again-after`, 7 and 30 days). `ticketledger.dispute.remind-before` (3 days) is how long before the deadline of a dispute the owner is reminded. `send-for` (23 hours) cannot be longer, because Stripe forgets the key that protects against paying twice after 24 hours. The time limits for Stripe are `ticketledger.stripe.connect-timeout` (5 seconds, 10 at most) and `read-timeout` (20 seconds, 25 at most).

Settings of payments are under `ticketledger.payment`. `provider` is who gets each new payment; payments from before stay with theirs. The extra time after a hold is `ticketledger.booking.cleanup.extra-time`, 5 minutes at most.

Settings of mails are under `ticketledger.mail`. `daily-limit` (100) has to fit your mail service; codes for new people stop at `daily-limit-for-new-people` (60), and all other codes at `daily-limit-for-codes` (80): for a forgotten password, a new app, a new email, and the proof for an account that only uses Google. So strangers cannot use up the mails for forgotten passwords, and nobody those for bookings and alerts. The other way round, `reserved-for-codes` (20) is kept for codes however many other mails wait, and `reserved-for-new-people` (10) of these for new people. While only that part is left, one address gets 5 codes in 24 hours (`ticketledger.login.code-requests.from-reserve`). A person gets at most 5 mails of one kind in 24 hours about their own account, admins and the owner 20 (`ticketledger.login.account-mails`). Settings of logins and their [limits](api.md#too-many-attempts) are under `ticketledger.login`, of codes by mail under `one-time-code`, of the app under `second-factor`, and the largest request under `request`.

Settings of old data are under `ticketledger.retention`. Each is a time with its unit, such as `90d`, or the word `never`, which deletes nothing. The shortest time is `1d`. An empty or mistyped value, or more than `36500d`, stops the start.

| Setting | Default | What is deleted after this time |
|---|---|---|
| `ended-logins` | `30d` | Logins that are over, with their refresh tokens. The newest one of each user stays, because a login from a new device is noticed by comparing. |
| `provider-messages` | `90d`, at least `30d` | The note that a message of Stripe is done. One that came again later would be worked on again. |
| `security-log` | `never` | Entries of the [security log](#security-log) |
| `admin-log` | `never` | Entries of the admin log. One about a refund that still runs stays. |

Stored answers for idempotency keys are always deleted after `ticketledger.booking.idempotency-key-ttl` (24 hours).

Settings of theatres are under `ticketledger.cinema`. They count where a theatre has not decided itself: `max-seats-per-customer` (10), `cancel-before` (3 hours), `break-after-show` (20 minutes). The others count for all theatres. `check-in-opens` (60 minutes) says how long before the start the door opens; it closes at the end of the show. Three are limits: `max-seats-per-screen` (1000), `max-price-lines` (500), and `plan-ahead` (365 days), so that nobody plans a show in a wrong year. `seat-map-poll-after` (4 seconds) tells apps how often to ask which seats are taken. Raise it if these requests become too many; apps follow with the next answer. `cancel-show` belongs to the job that ends the bookings of cancelled shows: `interval` (1 minute), `batch-size` (200 bookings in a run) and `time-budget` (1 minute). The job that completes bookings after the show has the same three under `ticketledger.booking.completion`.

A price for one seat lies between `payment.minimum-amount` (50.00) and `payment.maximum-amount` (10000.00). **Set the lowest one to what your Stripe account accepts:** an account that is paid out in another currency needs about 0.50 USD. Below that, Stripe refuses the payment, and nobody notices before a customer tries to pay. `booking.hold-duration` (10 minutes) counts for each show without its own time, and shows can choose between `shortest-hold` and `longest-hold` (5 and 15 minutes). The largest request is 64 KB, and below `/admin/` 256 KB, because a seat plan is sent as a whole (`request.max-admin-size`). A request has 20 seconds to arrive (`request.max-body-time`), and each wait for a client ends after 10 (`server.tomcat.connection-timeout`, which also counts while we answer). Requests are read before the login is checked, so strangers can fill memory with them: **put a proxy in front, and then set `server.tomcat.max-connections`**, for example to 2000.

Answers in JSON are compressed for clients that ask for it (`server.compression`). This makes a seat plan about seven times smaller.

All business settings are in [application.yaml](../src/main/resources/application.yaml) under `ticketledger`. Spring lets you override each one, for example with `TICKETLEDGER_BOOKING_HOLDDURATION=8m`. A currency with three decimals, such as KWD, stops the start, because the tables keep two.

`./gradlew bootJar` builds `build/libs/*.jar`. Flyway updates the database at the start. Several servers can run side by side. Each keeps 20 database connections open, so PostgreSQL's `max_connections` must fit.

A request waits 5 seconds at most for a connection, then it gets `503 SERVER_BUSY`. Two limits are set on each connection: nobody waits longer than 3 seconds for a lock, and a transaction that does nothing for 30 seconds is ended. They are sent as `options` of the JDBC driver, so **do not put `options` into `DB_URL`**: it would replace both. If the database gives no answer to a statement for 60 seconds, for example because the network is gone, the application closes the connection (`socketTimeout`). Flyway has a connection of its own with the first two limits but not the third, because a migration may take long.

Mails, refunds and the end of the bookings of a cancelled show start right after the commit, in the background: 10 at the same time, and up to 1000 wait for their turn (`ticketledger.work-after-commit`). What finds no place is not lost, its job does it. When the server stops, it first finishes the requests that run, which can take 30 seconds (`spring.lifecycle.timeout-per-shutdown-phase`), and then waits up to 20 seconds for these tasks. **So give it a minute before you kill it:** Docker, for example, waits only 10 seconds unless you set `stop_grace_period`.

### The two users of the database

Flyway changes the tables as `DB_USER`. The application logs in as `DB_APP_USER`, which may only read and change rows. So a hole in the application cannot drop a table ([why](decisions/021_the_application_has_few_rights_in_the_database.md)). At every start this user gets exactly these rights, and rights that it was given by hand are gone. The start stops if the user has special rights, belongs to another role or owns something, so make one only for the application.

With `docker compose`, the script [application-user.sh](../docker/application-user.sh) makes this user. On a server, make it once, as somebody who may create roles, before the first start with two users. Either run that script: it needs `psql`, and the variables `PGHOST`, `POSTGRES_DB`, `POSTGRES_USER` and `PGPASSWORD` (who makes the user), `DB_APP_USER` and `DB_APP_PASSWORD` (who is made). Or type it in `psql`:

```sql
CREATE ROLE ticketledger_app LOGIN;
\password ticketledger_app
```

To change the password, use the second line again, change `DB_APP_PASSWORD`, and start the application again. In a database from before PostgreSQL 15, everybody may create tables; take that away once with `REVOKE CREATE ON SCHEMA public FROM PUBLIC`.

### Updating a database

**Migration V23 deletes** all shows, seats, bookings, payments, refunds, stored answers for idempotency keys, and the entries of the admin log about bookings and shows. Accounts, rights, theatres, screens, movies, mails and `webhook_events` stay. It was written while there were only test data. If your database is older than V23 and holds something that you need, save it first. Afterwards each screen needs a seat plan and each theatre a price list. The time zone of theatres from before is set to `Asia/Kolkata`; the owner can change it.

**Migration V30** stops, and changes nothing, if a row has no value where one is needed, for example a booking without a status. The message names the rows. It also fills a new column in all refunds and removes indexes, and nobody can use these tables meanwhile. With 408,000 bookings this took about 3 seconds on a laptop.

**Before migration V31, stop all servers with the older version.** On them, cancelling a show fails afterwards. Mails about cancelled shows that were written before V31 and still wait keep the words of the admin.

### Stripe

At Stripe, send only these events to `/api/v1/webhooks/stripe`: `payment_intent.succeeded`, `payment_intent.payment_failed`, `refund.created`, `refund.updated`, `refund.failed`, `charge.dispute.created`, `charge.dispute.updated`, `charge.dispute.closed`, `charge.dispute.funds_withdrawn` and `charge.dispute.funds_reinstated`. Without `refund.failed` we hear only days later that a refund came back after it had worked. Without the five about disputes nobody hears that [a customer asks the bank for the money back](#a-customer-disputes-a-payment-at-the-bank), and the time to answer runs out. Set the endpoint's API version to the one of the `stripe-java` library in use; events of another version are usually still read, and if not, you get an alert.

Keep some money in the Stripe balance. If it is too low for a refund, the customer waits.

## Background jobs

| Job | Every | Does |
|---|---|---|
| `BookingCleanupScheduler` | minute | Ends holds that ran out more than 30 seconds ago: asks Stripe, closes the payment, releases the seats |
| `PaymentFollowUpScheduler` | minute | Asks about payments that are neither paid nor closed although the hold is over, 50 at most and for about a minute |
| `CancelledShowScheduler` | minute | Ends held and paid bookings of cancelled shows, 200 at most and for about a minute. The refunds are sent by the next job |
| `BookingCompletionScheduler` | minute | Makes paid bookings `COMPLETED` when their show is over, for about a minute. The others wait for the next run |
| `RefundScheduler` | minute | Works on refunds that are due, 50 at most and for about a minute: asks Stripe how they stand, and sends them again where that is safe. Asks once more about refunds that worked, 7 and 30 days later, because they can still fail |
| `DisputeScheduler` | hour | Reminds the owner of disputes that wait for an answer and end in less than 3 days, once for each deadline |
| `MailScheduler` | minute | Sends mails that are due, 50 at most and for about a minute |
| | hour | Deletes mails 30 days after they were sent, and 90 days after they were given up. Mails about codes go after a day |
| `OneTimeCodeScheduler` | hour | Deletes codes and registrations after 24 hours, and unfinished set-ups of apps and logins with Google |
| `LoginAttemptScheduler` | hour | Deletes counters of login attempts after 24 hours |
| `OldDataScheduler` | hour | Deletes [old data](#configuration) in small steps, for about a minute. The rest waits for the next run |

Each runs on one server at a time and may safely run twice. `security_events` and `admin_audit_log` keep everything unless you set a time for them.

## Watching it

| Path | Port | |
|---|---|---|
| `/livez`, `/readyz` | API, 8080 | Whether it runs, and whether it takes requests. Open to everybody, for a load balancer. |
| `/actuator/health`, `/actuator/metrics`, `/actuator/prometheus` | 8081 | No login. Reachable only from the same computer, unless you set `MANAGEMENT_ADDRESS`. |

Metrics of our own, next to the usual ones of Spring Boot:

| Metric | Tags | Look at it because |
|---|---|---|
| `business.booking.attempt` | `status`, `reason`, `theater_id` | `reason` is the error code. Many `SEAT_ALREADY_BOOKED` are normal in a rush; many `PRICE_CHANGED` mean that an app shows old prices; `INTERNAL_ERROR` never is. |
| `business.booking.attempt.latency` | `status`, `theater_id` | Rises when customers wait for locks |
| `business.refund.open` | `status` | Refunds that customers do not have yet. `needs_person` above zero: [somebody has to act](#who-is-still-owed-money). `open` that keeps growing: Stripe does not answer. Every server reports the same number, so do not add them up. |
| `business.mail.waiting` | | Mails that are not sent yet. If it keeps growing, [the mail service does not take them](#mails-do-not-arrive). Every server reports the same number. |
| `business.mail.attempt` | `status` | `waiting`: it failed and is tried again. `gave_up`: nobody gets this mail. |
| `async.execution.failure` | `method`, `exception` | A task after the commit failed |

`theater_id` is `global` if the theatre is not known. A booking that needed retries counts once.

Also watch `hikaricp.connections.pending`. If it stays above zero, requests wait for a database connection, and virtual threads do not help against that. In the log, `got no connection to the database` comes with the number of connections in use and of those who wait. It looks the same if the database does not answer at all.

To find a request, search the log for the `X-Request-ID` that the client got. It stands on each line that belongs to the request, also on those of the mails and refunds that start right after it. Each run of a job has an ID of its own, such as `job-0b9f...`. If a job sends a mail later, the line has the ID of the job and names the mail.

### Security log

The table `security_events` says who changed rights, and what looks like an attack: logins of admins and the owner, wrong passwords until a pause, tokens that were used twice, attempts to reach a foreign theatre, changed emails, deleted and blocked accounts. The owner reads it with `GET /api/v1/owner/security-events`. It never holds an email, code, password or address. Nobody is alerted, so look at it from time to time.

## Things a person has to do

### Who is still owed money

`GET /api/v1/owner/refunds?needsPerson=true` lists the refunds that wait for you, with the IDs at the payment provider in `atProvider`. An alert was sent for each one to `ADMIN_ALERT_EMAIL`, because only the owner can settle it. The admin who asked for a refund hears only that it was refused and the ticket is valid again. All others go on by themselves. `stillOwed` is what the customer has not got yet, from us or through the bank.

To solve a case:

1. Look up `atProvider.paymentId` in Stripe's dashboard, and read `lastError` of the refund. **The refund may have worked without our knowing.** Then settle it as in step 3; we ask Stripe ourselves, and the answer is `ALREADY_PAID`.
2. If there is no refund that worked, make one there over what is still owed. Stripe tells us, and the refund, the booking and the seats are finished by themselves.
3. If the customer's card cannot take the money, pay in another way, and then settle the refund:

   ```sh
   curl -X POST https://<your server>/api/v1/owner/refunds/<refund>/settle -H "Authorization: Bearer <accessToken>" -H "Content-Type: application/json" \
     -d '{"how": "BANK_TRANSFER", "reference": "<number of the transfer>"}'
   ```

This needs a code of the authenticator app from the last 5 minutes. It ends the booking, frees seats that were still sold, writes to the customer that the money is paid back, and stands in the log as `SETTLE_REFUND`. After a second charge (`DUPLICATE_PAYMENT`), the booking and its seats stay as they are. All answers are in the [API guide](api.md#settling-a-refund-by-hand).

- **Settle only after the customer has the full amount.** We believe you, and it cannot be undone.
- **With `409 WARNING_NOT_CONFIRMED`, a part is paid already.** The answer names that part and the rest. Pay only the rest, and send the request again with `"understood": true`. If the payment is disputed, the warning says what that means, and you also need `"understoodDispute": true`.
- **If the customer disputes the payment, do not pay before that has ended.** A lost dispute has paid the customer already. If it covers all that is owed, settle with `"how": "DISPUTE"`. If not, pay the rest first.
- **With `503`, do not pay.** Stripe still works on the refund, or gives no clear answer. Try again later.
- If you get the alert "A customer may be paid twice", Stripe has paid a refund after you had settled it. Compare both payments.

A refund that is made in the dashboard for a valid ticket, without a refund here, does not change the booking, but [sends an alert](#a-message-about-a-payment-needs-a-person).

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
| `NEEDS_PERSON` | An alert was sent to `ADMIN_ALERT_EMAIL`. The row stays like this after you have solved the case, until it is [deleted](#configuration) after 90 days. |

What to do after each alert:

| Alert | What to do |
|---|---|
| A message from a payment provider cannot be read | Open the event at the provider. **Sending it again does nothing**, because it counts as done. If a payment of ours succeeded, pay it back there or repair the booking by hand. If this happens for every message, set the API version of the endpoint to the one of our library. |
| Somebody has paid, but we do not know this payment | Look at the payment at the provider. Often it belongs to another environment that uses the same account. If nobody gets a ticket for the money, pay it back there. |
| A customer has paid a wrong amount and is owed the money | There is no ticket, and the seats are free. Pay the full amount back in Stripe's dashboard; the case then [closes by itself](#who-is-still-owed-money). Find out why the amount was wrong, because we give it to the provider ourselves. |
| A customer gets money back, but the ticket may still be valid | Somebody has made a refund in the dashboard. If it pays the full amount, ask for the refund here as well: that finds this one, does not pay again, and frees the seats. |
| A refund from the dashboard failed, a customer may be owed money | Look in the dashboard whether the customer has the money. We do not try again by ourselves. |
| A customer disputes a payment at the bank, and all others about a dispute | See [below](#a-customer-disputes-a-payment-at-the-bank) |
| A payment came for a booking that does not wait for one | Compare the booking with the payments of this customer at the provider. If there is no ticket for this money, pay it back there. |

### A customer disputes a payment at the bank

Somebody asks their bank to take a payment back, for example because they do not know it on their bill. Stripe takes the money from us at once, often with a fee, and gives us 7 to 21 days to answer. **Without an answer the money is lost.** We only watch and tell you: the ticket stays valid, and only you can answer, in Stripe's dashboard.

`ADMIN_ALERT_EMAIL` gets a mail when a dispute begins, when it waits for an answer again, 3 days before the deadline, and when it ends. Each one names the booking, the deadline, what we have paid back, whether somebody has come in with a ticket, and what to do. `GET /api/v1/owner/disputes?open=true` lists those that have not ended.

| `status` | What to do |
|---|---|
| `INQUIRY_NEEDS_RESPONSE` | The bank only asks, and no money has moved. Answer in time, or it can become a real dispute. |
| `NEEDS_RESPONSE`, `APPEAL_NEEDS_RESPONSE` | Send the evidence in Stripe's dashboard before the deadline. That somebody came in, or that we have paid back already, is good evidence. |
| `..._UNDER_REVIEW` | Wait. The bank can take 75 days. |
| `WON`, `INQUIRY_CLOSED` | It has brought the customer nothing. A refund that we owe is still owed. |
| `LOST` | The customer has the money. **Do not pay it a second time.** |
| `PREVENTED` | It ended before the bank took the money. Look in the dashboard whether the customer has got it in another way. |
| `UNKNOWN` | Stripe uses a word that we do not know. Look in the dashboard, and pay nothing by hand before that. |

While a dispute is open, Stripe refuses a refund of this payment; only while the bank just asks, a full refund is still possible. A ticket that was to be paid back is then valid again. If the customer has no ticket for the money, the refund waits for you, and you settle it after the end of the dispute. If a dispute is won after it had closed a refund, that refund [waits for you again](#who-is-still-owed-money), because the customer does not have the money any more.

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

### Mails do not arrive

```sql
SELECT id, kind, status, attempts, last_error, next_attempt_at
FROM mails
WHERE status IN ('WAITING', 'GAVE_UP')
ORDER BY created_at DESC;
```

`WAITING` goes on by itself, with pauses that grow from a minute to an hour. If the mail service is away, there is nothing to do but to wait: a mail is given up only 48 hours after its first try, and a code after 15 minutes, because its reader asks for a new one. If `last_error` says that the login was refused, `MAIL_USERNAME` or `MAIL_PASSWORD` is wrong.

`GAVE_UP` is an error in the log too. The mail server said that the address does not exist, or the time was over. For an alert (`ADMIN_ALERT`), read the text in `body`. To send a mail once more after the cause is gone:

```sql
UPDATE mails SET status = 'WAITING', first_attempt_at = NULL, next_attempt_at = now() WHERE id = '<mail>';
```

`SENT` means that the mail service has taken it. Whether it arrived is only known there. `SKIPPED` was never sent on purpose: nobody can have this address, or nobody may get this code.

If the log says `Nobody gets a code by mail for ... before 00:00 UTC`, the part of the day for this kind of code is used up, and also the codes that are kept for a long queue. Look for somebody who asks for many codes, or raise `daily-limit` and the two limits below it if your mail service allows more.

### A big show is cancelled

Each customer with a ticket gets two mails: that the show is cancelled, and later that the money is paid back. With a mail service that takes 100 mails a day, a show with more than 50 paid bookings does not fit into one day.

- 80 of the 100 are for mails like these. Those that do not fit wait until 00:00 UTC and go on then, for as many days as it takes. Alerts and codes go first.
- Waiting mails count for today. So as long as many wait, only the 20 that are kept for codes are left: 10 of them for new people, and 5 in 24 hours for one address. After that the answer is `503 NO_MORE_MAILS_TODAY`.
- If your mail service takes fewer mails than `daily-limit` says, it refuses the others. **After 48 hours from its first try, such a mail is given up** (`ticketledger.mail.try-for`).

So raise the limit at your mail service and `daily-limit` with the two limits below it, before you cancel or soon after. For mails that were given up, use the statement [above](#mails-do-not-arrive). The money does not depend on the mails.

The refunds go out 50 in a minute at most. Look at the balance at Stripe before you cancel: if it is too low, customers wait. If a booking cannot be ended, the log says `of a cancelled show was not ended`, and the job tries again each minute.

### The scanner fails

- **Only the camera or the QR code:** type the code that stands below it. Small letters work too.
- **`ALREADY_CHECKED_IN` a moment after the first scan:** the first answer got lost on its way, and this person may go in.
- **No connection to the server:** no ticket can be checked, and there is no offline mode. A list that was loaded before from `GET /api/v1/admin/showtimes/{id}/bookings?status=CONFIRMED` helps: it has the names and seats of the show, but refunds since then are missing. Whoever is let in like this has no entry in the system. So their code still works, and the customer can still cancel until the limit of the theatre.
- **Everybody gets `CHECK_IN_CLOSED`:** compare `opensAt` in the answer with the clock, and look at `ticketledger.cinema.check-in-opens`.

An entry that was a mistake cannot be taken back.

### A customer writes "delete me"

Customers delete their account themselves, with `DELETE /api/v1/me`. There is no way for the owner to do it for them. Somebody who cannot log in uses "forgot password" first. If the answer is `ACCOUNT_STILL_NEEDED`, it [names what is in the way](api.md#deleting-the-account), such as a ticket for a coming show.

Tell them what stays: their bookings, payments and refunds. Theatres do not see the name and the email any more, but **both stay in the table `users`**, and mails that were sent stay in `mails` for up to 30 days, those that were given up for 90. Nothing deletes the row in `users` [yet](roadmap.md#known-gaps).

### Somebody has taken over an account

The old address gets a mail when the email of an account changes, and it asks to answer at once. "Forgot password" does not work with the old address any more.

1. **Find the account.** By the new email, if the customer knows it: `GET /api/v1/owner/users?email=`. Otherwise by a booking: `SELECT user_id FROM bookings WHERE id = '<booking>'`.
2. **Block it** with `POST /api/v1/owner/users/{id}/disable`. This ends all sessions at once. Paid tickets stay valid, so whoever has the codes can still come in.
3. **Make sure who is writing to you.** An answer from the old address shows only that this person reads that mailbox. Ask for something else too, such as the dates of old bookings.
4. **Give the account back.** Only the database can set the old email again:

   ```sql
   UPDATE users SET email = '<old email>', email_verified_at = now() WHERE id = '<user>';
   ```

   If somebody has made another account with this email, PostgreSQL refuses it. If an app of the stranger is connected, remove it with `DELETE /api/v1/owner/users/{id}/authenticator`. Then unblock the account with `/enable`, and let the customer use "forgot password". That sets a new password and removes all logins with Google.

If the email is still the old one, none of this is needed: "forgot password" ends all sessions and locks the stranger out, and an app that the stranger has connected is removed as in step 4.

### The account of an admin is stolen

`/disable` works only for customers, so remove the admin: `DELETE /api/v1/owner/admins/{id}`. This ends all sessions and all rights at once. The answer lists the invitations that are still open; revoke those that you do not know, because another account could use them. Then look at the admin log and the [security log](#security-log): which shows, prices and refunds were changed, and when. What was refunded stays refunded.

The person chooses a new password with "forgot password", and, if a stranger has connected an app, you remove it with `DELETE /api/v1/owner/users/{id}/authenticator`. Only then send a new invitation. Older ones do not work for this person any more.

### The account of the owner is stolen

Nobody can stop it through the API, only the database can. Find the account by its role, as in [the next section](#the-owner-has-lost-the-phone-and-the-recovery-codes), and block it. The last `UPDATE` revokes the invitations that the stranger may have made:

```sql
BEGIN;
SELECT id FROM users WHERE id = '<owner>' FOR UPDATE;
UPDATE users SET disabled_at = now(), disabled_reason = 'Stolen' WHERE id = '<owner>';
UPDATE sessions SET revoked_at = now(), end_reason = 'ACCOUNT_DISABLED' WHERE user_id = '<owner>' AND revoked_at IS NULL;
UPDATE admin_invitations SET revoked_at = now(), revoked_by = created_by
    WHERE created_by = '<owner>' AND accepted_at IS NULL AND revoked_at IS NULL;
INSERT INTO security_events (kind, subject_id, detail) VALUES ('ACCOUNT_DISABLED', '<owner>', 'by hand in the database');
COMMIT;
```

Customers and admins can go on. **Do not start the application with `OWNER_EMAIL` and `OWNER_PASSWORD` meanwhile:** without an active owner it would create a second one. Then see what the stranger did, above all `INVITATION_ACCEPTED` and `ACCESS_GIVEN`:

```sql
SELECT created_at, kind, subject_id, theater_id, detail FROM security_events
WHERE actor_id = '<owner>' OR subject_id = '<owner>' ORDER BY id DESC LIMIT 100;
```

Make sure that only you can read your mailbox. Then set your email again, in case it was changed, and open the account:

```sql
BEGIN;
UPDATE users SET email = '<your email>', email_verified_at = now(), disabled_at = NULL, disabled_reason = NULL
    WHERE id = '<owner>';
INSERT INTO security_events (kind, subject_id, detail) VALUES ('ACCOUNT_ENABLED', '<owner>', 'by hand in the database');
COMMIT;
```

Use "forgot password" at once: it sets a new password and removes all logins with Google. If a stranger has connected an app, remove it as in the next section. At last, remove the admins that you did not invite.

### The owner has lost the phone and the recovery codes

For everybody else, the owner removes the app with `DELETE /api/v1/owner/users/{id}/authenticator`, after making sure, not by mail, that it is really this person. For the owner, only the database helps:

```sql
SELECT id FROM users WHERE role = 'OWNER' AND disabled_at IS NULL AND deleted_at IS NULL;
```

```sql
BEGIN;
SELECT id FROM users WHERE id = '<owner>' FOR UPDATE;
DELETE FROM authenticators WHERE id = '<owner>';
DELETE FROM authenticator_setups WHERE id = '<owner>';
DELETE FROM recovery_codes WHERE user_id = '<owner>';
UPDATE sessions SET revoked_at = now(), end_reason = 'APP_REMOVED' WHERE user_id = '<owner>' AND revoked_at IS NULL;
INSERT INTO security_events (kind, subject_id, detail) VALUES ('AUTHENTICATOR_REMOVED', '<owner>', 'by hand in the database');
COMMIT;
```

Then log in and connect a new app with the code from the mail.

### Bookings that stay HELD

If a hold is more than ten minutes over and still `HELD`, look for `Cleanup failed for booking` in the log. (`holds wait for the next run` is normal for a few minutes while the provider is slow.) If nothing is there, check in the table `shedlock` which server has the job.
