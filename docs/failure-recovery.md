# Failure recovery

What TicketLedger does when a client, a server, the network, Stripe or the mail service fails. For developers who change these paths, and for whoever has to explain what happened to a booking.

Three promises hold in every case:

1. **The database decides.** A booking is confirmed when its row says so, not when an email was sent.
2. **Nobody loses a seat to a late payment.** Whoever has the seat when a hold is over keeps it. The late payer gets the money back.
3. **Money we owe stays visible.** Each refund is a row in the table `refunds`, saved before Stripe is asked. It is `SUCCEEDED` only after Stripe has said so.

## What can go wrong

### While seats are held

| What happens | What we do |
|---|---|
| Two people want the same seat | The seat rows are locked. One gets 201, the others 409. |
| A lock takes longer than 3 seconds, or a deadlock | Up to 3 retries with growing pauses, then 503. The client repeats with the same key. |
| The server dies before the commit | PostgreSQL rolls back. Nothing was held. |
| The server dies after the commit, before the answer | The client repeats with the same key and gets the stored answer. |
| The same request arrives twice at once | The second waits for the first and gets the same answer. |
| One customer books twice in a show at once, with two keys | The second waits, and is told about the unpaid booking of the first. |
| The show is moved, or a price changes, while the customer chooses | 409 with the new value. Nothing is held. |

### While the customer pays

| What happens | What we do |
|---|---|
| Stripe does not answer when the payment is opened | 503, and the seats stay held. The client repeats, and we use the same key, so there is still only one payment. |
| The hold ends while the payment is being opened | 409. The ID is stored, and a job closes the payment. |
| The customer leaves | The hold runs out. A job closes the payment and then releases the seats, 30 to 90 seconds later. |
| A card is declined | The hold stays until it runs out, and the customer can try again with the same payment. |
| The bank still checks the customer when the hold ends | The seats wait up to 5 more minutes, but never beyond the start of the show. |
| Stripe is silent when the hold ends | The same 5 minutes. After two questions without an answer, a run of the job asks no more: holds past their extra time expire, the others wait for the next run. The same when a run has used up its time. |
| Stripe says that it does not know the payment | This proves nothing, because the ID came from Stripe: most likely our key belongs to another account. Treated like silence, with an error in the log. |
| The seats are released without a clear answer, or the showtime is paused | Another job asks until the payment is paid or closed, first every minute, later every hour. Money that comes is [late](#late-payments). |
| The webhook never arrives | A job asks Stripe at the end of the hold, and confirms the booking if it was paid. |
| The webhook arrives twice, also at the same time | The table `webhook_events` knows each event. The second one waits for the first, gets 200 and changes nothing. |
| Two different events say the same | The payment row is locked, and a payment that already succeeded is left alone. |
| We cannot work on a webhook now, because a row is locked | Nothing is saved, also not the event. Stripe gets 503 and sends it again. |
| The webhook has another API version | We read it anyway. If that fails, Stripe gets 200 and a person is told. |
| The payment is not one of ours | Without our payment ID it is ignored. With an ID that we do not have, a person is told. |
| The amount or the currency is wrong | No ticket, and the seats are released. The refund is stored as `NEEDS_PERSON`, and a person is told once. We do not pay back by ourselves, because this should never happen. |
| The account of the customer is deleted | No ticket. The seats are released, and the money goes back by itself. |
| The booking is neither held, expired nor cancelled | The payment is recorded, and a person is told. |
| "Failed" arrives after "succeeded" | The payment stays paid. Only the try is stored. |
| The payment succeeds after the hold ran out | [The seats if all are still free, otherwise the money back.](#late-payments) |
| The customer is charged twice | [The second payment goes back by itself.](#charged-twice) |
| A refund from the dashboard is reported before the payment | We know the Stripe ID since the payment was opened, so a person is told. |

Each try to pay is kept in `payment_attempts`, also if its message comes late or only an answer of Stripe tells us about it.

#### Charged twice

A message about a successful payment names another Stripe ID than the one we opened. This should not happen, because a booking has one payment. If it does, the charge gets a row of its own in `payments`, and a refund of the kind `DUPLICATE_PAYMENT` that is sent after the commit. It never gives a ticket, and never changes the booking, its seats or the first payment, whatever state they are in. If it cannot be paid back, a person is told, and the alert says that the ticket is not affected.

### While the customer cancels a hold

This is about a booking that is [not paid](booking-lifecycle.md#from-click-to-ticket). A paid one is a [refund](#while-money-goes-back). The payment is closed at Stripe before the seats are free.

| What happens | What we do |
|---|---|
| Stripe does not answer, or cannot say that the payment is closed | 503. The booking and the seats stay as they are, because money could still come. The customer tries again, or the hold runs out. |
| Stripe says that it is paid | The booking is confirmed, and the customer gets 409. |
| The webhook or the job at the end of the hold is faster | The second look at the booking finds that. The customer gets 409, and the seats are released only once. |
| The payment is being opened in another window at the same time | That window gets 409 and no secret. The ID is stored, and a job closes the payment. |
| The server dies after Stripe has closed the payment | The booking is still held. Cancelling again works, and otherwise the hold runs out. |
| The customer cancels twice | The same answer. |
| Money arrives all the same | It goes back by itself, also if the seats are still free: the customer did not want them any more. The next customer keeps the seat. A wrong amount goes to a person. |

### While a show is cancelled

The show is cancelled first, and then a job ends its bookings one by one ([why](decisions/019_cancelling_a_show_is_one_short_step.md)).

| What happens | What we do |
|---|---|
| The server dies after the show was cancelled | The show is cancelled for good. The job looks each minute for bookings that still wait, and goes on. |
| One booking cannot be ended | The error is in the log. The job goes on with the others and tries this one again in the next run. |
| Two servers work on the same show | The booking is locked and looked at again, so each one is ended once. |
| Somebody pays at this moment | If the show is cancelled already, there is no ticket and the money goes back. If the ticket came first, the job finds it and pays it back. |
| A payment is still open | The follow-up job closes it. Money that comes before goes back. |
| The customer cancels before the job has come to the booking | The same refund as by the job, also after the limit for cancelling. |
| A refund was running already | It goes on, and there is no second one. The customer gets one mail that the show is cancelled. If Stripe refuses the refund, a person has to act. |
| Stripe refuses the money for a cancelled show | `NEEDS_PERSON`. The ticket is never valid again. |

### At the door

| What happens | What we do |
|---|---|
| The same ticket is scanned at two doors at once | The booking and the ticket are locked. One gets in, the other gets 409 with the time of the first entry. |
| The answer to a scan gets lost | Scanning again gives 409 `ALREADY_CHECKED_IN`, with a time a moment ago. |
| The customer cancels while somebody of the group comes in | The first one counts. After the entry, cancelling gets 409. After the cancel, the door gets 409. |
| An admin refunds while somebody comes in | The same. If the admin had only confirmed that the show has begun, the refund is refused once more, because nobody has read yet that somebody is inside. |
| The refund of a ticket is refused before the show | The same code is valid again. |
| The server or the network is away | Nobody can be checked. [What to do](operations.md#the-scanner-fails). |
| The job that completes bookings after the show stops or fails for one of them | It keeps no list, so the next run finds what is left. |

### While a customer is deleted or blocked

An account cannot be deleted while it has an unpaid booking, a ticket for a show that is not over, or a refund that is not finished. Money can still arrive for a booking that had ended before.

| What happens | What we do |
|---|---|
| A payment arrives after the account was deleted | No ticket. The money goes back by itself, and the mail about it goes to the old address. |
| The customer deletes the account and pays or books in the same moment | One waits for the other. Either the ticket or the hold is there first, and the account stays, or the account is gone, and there is no booking or the money goes back. |
| An old booking has to be refunded after the account was deleted | It works as always. |
| A blocked customer had an unpaid booking | It runs out by itself. If the payment still arrives in time, there is a ticket. |
| A blocked customer comes to the door with a paid ticket | The ticket is valid. The owner decides about the account, not about what is paid. |
| A refund for a blocked customer | Goes on as always, with its mails. |

### While money goes back

| What happens | What we do |
|---|---|
| Stripe does not answer, or answers with something that is not a clear no, such as 401, 409, 429 or 5xx | We do not know if the customer was paid. The refund stays `OPEN`, and a job goes on. An admin who asked for it gets 202. |
| Stripe accepts the refund but is not finished | `PENDING`, also 202 for an admin. This can take 45 days if our balance at Stripe is too low. After 24 hours a person is told once. |
| Stripe refuses an admin refund, or it fails | `REFUSED`: the ticket is valid again, the admin is told and may try again with a new key. If the show began or was cancelled in the meantime, a person decides. |
| Stripe refuses the refund of a customer who has cancelled, or it fails | `REFUSED`: the ticket is valid again. **The customer gets a mail that says so**, and a person is told. If the show began or was cancelled in the meantime, a person decides. |
| Stripe refuses an automatic refund, or it fails | `NEEDS_PERSON`: this customer has no ticket for the money, so we still owe it. |
| No clear answer for 24 hours | `NEEDS_PERSON`, and a person is told. A ticket that an admin or the customer gave back becomes `REFUND_FAILED` and keeps its seats. |
| The server dies at any moment | The row is in the table. The job goes on with it once the reservation of two minutes is over. If many refunds wait, that takes longer. |
| Stripe has paid, but we could not save it | The row stays open. The next attempt finds the refund at Stripe and saves it. |
| Stripe says "already refunded" | We look the refund up and take its real status. |
| Somebody refunds the payment in Stripe's dashboard first | Each attempt looks for a refund before it asks for one, so nothing is paid twice. |
| The money comes back weeks after a refund worked | Stripe reports it, and the refund becomes `NEEDS_PERSON`. The seats stay with whoever has them now. If that message is lost, we ask ourselves 7 and 30 days after the refund. Without an answer to the last question we ask again each day. "Not found" changes nothing, because it proves nothing. |
| The request, the job and another server work at once | An attempt reserves the row for two minutes. Only one gets it. |
| Stripe's messages arrive twice or in the wrong order | A refund that has failed never counts as paid again. Everything else that is finished stays as it is. |

An attempt first asks Stripe which refunds the payment has, and sends the refund only if there is none. It uses **one Stripe idempotency key for the whole life of a refund**. Stripe may forget a key after 24 hours, so from 23 hours after the first call we only look and send nothing more. The pauses between attempts start at a minute and double up to an hour. Why it works like this: [decision 010](decisions/010_refunds_are_stored_and_repeated.md).

#### Settled by hand

If Stripe cannot pay, the owner pays in another way and [settles the refund](operations.md#who-is-still-owed-money). This is possible only for `NEEDS_PERSON`.

| What happens | What we do |
|---|---|
| Stripe has paid after all | We ask once more before we save anything. The refund is finished as paid by Stripe, and the owner is told `ALREADY_PAID`. |
| Stripe has paid only a part | 409 with the part and the rest, and nothing changes until the owner confirms. |
| The payment is disputed | 409 with what that means for the money, and a yes of its own. Closing it with `DISPUTE` works only if the disputes cover all that is owed. |
| The owner names a refund that has failed, or a part that was counted before | 409 with what is still owed. |
| Stripe still works on it, or gives no clear answer | 503, and nothing changes. |
| Two people settle at once, or Stripe's message comes in between | The first one counts. The other gets 409. |
| Stripe reports a refund after it was settled | Nothing changes, but a person is told that the customer may be paid twice. If the refund at Stripe was the one named when settling, that is no surprise. |
| Stripe reports that a refund failed after it was settled | Nothing changes, and a person is told. |

#### While a customer disputes a payment

The bank can give a customer the money back too, so the danger is to pay twice. One place, `CustomerMoney`, adds up what we, the owner and the bank have paid. Settling, alerts and mails all ask it.

| What happens | What we do |
|---|---|
| A dispute begins, waits for an answer or ends | It is stored and [the owner is told](operations.md#a-customer-disputes-a-payment-at-the-bank). The ticket stays valid. |
| Messages arrive twice or in the wrong order | The newest time of Stripe counts; with the same time, the later step. |
| The message does not say which payment it is | It is stored, and the owner is told. Once a later message names the payment, the owner is told again. |
| A refund is asked for while the payment is disputed | Stripe refuses it, and the usual rules for a refusal count. The alert warns against paying by hand before the dispute has ended. |
| One payment has several disputes, or a dispute is about a part | All of them are added up. What is missing is still owed. |
| A dispute is in another currency | We cannot compare it, so the owner has to find out how much the customer has got. |
| A dispute is won after it had closed a refund | The refund becomes `NEEDS_PERSON` again over what is really owed, unless another dispute covers it. |

### While a mail goes out

Each mail is a row in the table `mails`, saved in the same transaction as the change that it tells about ([why](decisions/013_mails_are_rows_in_the_database.md)). So there is either both or neither. It is sent right after the commit, and a job repeats what failed.

```mermaid
stateDiagram-v2
    [*] --> WAITING: saved with the change
    WAITING --> SENT: the mail server took it
    WAITING --> WAITING: no clear yes, try again later
    WAITING --> SKIPPED: nobody may or can get it
    WAITING --> GAVE_UP: address refused, or time over
```

| What happens | What we do |
|---|---|
| The mail server is away, or refuses our login | The mail waits. The pauses grow from a minute to an hour, for 48 hours after the first try. A run of the job stops at the first mail that finds no server. |
| The mail server says that the address does not exist (a code beginning with 5.1) | `GAVE_UP` at once, with an error in the log. Any other refusal can be about us or a limit, so the mail is tried again. |
| The server dies after the commit, before the mail | The row is in the table, and the job sends it. |
| The server dies after the mail went out, before we saved that | The mail goes out **a second time** five minutes later. Both copies have the same `Message-ID`, so many mail programs show one; only a mail with a code gets a new code and a new ID. A lost mail would be worse than a double one. |
| The change is rolled back | There is no mail either. |
| The mail service takes no more mails today | New people get no code after 60 mails of the day, and nobody gets one after 80. The rest is for bookings, alerts and warnings. |
| Many other mails wait, for example after a big show was cancelled | 20 mails of each day are still kept for codes, 10 of them for new people. One address gets 5 of these in 24 hours (429), so that nobody can use them up for all others. When they are gone: 503. |
| Only the mails that are kept for codes are left | All others wait until 00:00 UTC, without counting as tried. Codes and alerts go out. |

A mail is given up [visibly](operations.md#mails-do-not-arrive), and an alert is also in the log as an error, whatever happens to its mail.

### While somebody waits for a code

A code is made in the moment in which its mail goes out, and only a hash of it is stored. Therefore:

| What happens | What we do |
|---|---|
| The mail has to be sent again | Each try contains a new code, and the one before stops working. The 15 minutes count from the last try. |
| The mail server is away for longer than 15 minutes | The mail is given up. The user asks for a new code. |
| Somebody asks twice before the first mail is out | If it is about the same registration, only the newer mail is sent. After "forgot password" both codes work, each with its own `resetId`, and using one ends the other. |
| The same code arrives twice at the same moment | One of them works. |
| The answer to a right code gets lost | Repeating it gives `CODE_INVALID`. The account exists, so the user can log in. |
| Two people register the same email | Each code fits only its own registration. Whoever reads the mailbox decides which one becomes the account. |
| Two people want to change to the same email | The first right code counts. The other gets 409, also if the address was registered in the meantime. |

### While somebody logs in

| What happens | What we do |
|---|---|
| The service with the leaked passwords does not answer within 2 seconds | A new password is accepted, with a warning in the log. The next login looks again. |
| ... at a login | Nobody notices. The look runs in the background, and the login never waits for it. |
| Google does not answer | We need only its public keys, and keep them in memory for up to 13 hours. After that, or after a restart, new logins with Google get 401, and the log names the reason. Sessions that are open stay open, and passwords work. |
| Two first logins with Google at the same moment | One account, and both get in. |

### Around it

| What happens | What we do |
|---|---|
| More work after commits than places for it | The request answers as always. A task that finds no place, and everything that still waits when the server stops, is done by its job in one of the next runs. |
| The database does not answer any more, or the network to it is gone | The statement ends after 60 seconds, and the connection is closed. What was committed counts, and clients repeat with the same key. |
| Several servers run the same job | A lock in the table `shedlock` lets one of them work. |
| A server dies while it runs a job | The lock ends after 10 minutes at most, and another server takes over. |
| All connections to the database are in use | After 5 seconds the request gets 503 with `Retry-After`. Stripe sends its message again. |
| ... while a job runs | The job stops, because every further row would wait in vain. Its next run goes on. If its lock cannot be released either, it is tried again each second. Only if no connection becomes free until the lock ends by itself, after 10 minutes, the runs until then do nothing, and the log says so. |
| ... after Stripe has answered | The answer cannot be saved. The jobs ask Stripe again how it stands before they do anything. |
| A server hangs in the middle of a transaction | PostgreSQL ends the transaction after 30 seconds, and its locks are free. |

## Late payments

Anna holds a seat, pays slowly, and her hold runs out. The seat is released and Ben takes it. Then Stripe tells us that Anna has paid.

Ben keeps the seat, also if he only holds it and has not paid yet. Anna gets her seats only if nobody has taken any of them.

```mermaid
flowchart TD
    A[Anna's payment succeeds after her hold ran out] --> B[Lock the payment, her booking, the showtime, her seats]
    B --> C{Is the showtime on sale and every seat free?}
    C -->|Yes| D[Anna: CONFIRMED, seats SOLD]
    C -->|No| E[Anna: REFUND_REQUIRED]
    E -->|Stripe has paid it back| F[Anna: REFUNDED]
    E -->|refused, or unclear for a day| G[Anna: REFUND_REQUIRED_MANUAL]
```

- **All or nothing:** if one of several seats is taken, Anna gets all of the money back and no seat.
- **Blocked by the theatre:** counts as taken. The money goes back, and the seat stays blocked.
- **Paused, cancelled or begun:** the money always goes back, also if the seats are free. This holds too if the customer paid in time and we learn of it only now: they never got a confirmation.
- **The refund is saved with the decision and sent after the commit.** So a slow Stripe never keeps the seats locked, and a server that stops loses nothing.
- **Traces:** `system_cancellation_reason` of the booking says why, and the audit log has an entry `AUTO_RECLAMATION_CONFLICT`.

The 30 seconds that we wait after a hold ran out exist to make this rare. The reasons are in [decision 008](decisions/008_late_payments_never_displace.md).

## Where this is tested

| Test class | Covers |
|---|---|
| `ConcurrencyIntegrationTest` | Simultaneous bookings, repeated requests, lock timeouts |
| `SeatOwnershipIntegrationTest` | Late payments, seats during a refund, pausing against booking, the lock order, the database guard |
| `BookingCancellationIntegrationTest` | Cancelling against a webhook, the job and the opening of a payment, a silent Stripe, late money |
| `BookingRulesIntegrationTest`, `OneHoldPerShowIntegrationTest` | Another price or start than the customer saw, limits, two requests of one customer |
| `TicketCancellationIntegrationTest` | Customers cancel tickets: the limit, a refused refund, against an admin and against cancelling the show |
| `CheckInIntegrationTest` | One ticket at several doors, an entry against a cancel and a refund, who sees the codes |
| `BookingCompletionIntegrationTest` | Bookings after the show: a job that fails or runs twice, a refused refund |
| `AccountDeletionIntegrationTest`, `UserBlockingIntegrationTest` | Deleting against booking and paying, what keeps an account, blocked customers |
| `EmailChangeIntegrationTest`, `OwnAccountIntegrationTest` | Another email, the proof, the last way to log in, at once |
| `ShowCancellationIntegrationTest`, `CancelledShowIntegrationTest` | A cancelled show with bookings in every state, a job that fails or runs twice, late money, and that it is final |
| `ShowChangeInTheLastMomentIntegrationTest` | A new booking, a late payment, a customer who cancels, a refused refund and the completing job, while the show is paused or cancelled |
| `BlockedSeatsIntegrationTest`, `ShowtimeRaceIntegrationTest` | Blocked seats, and admins who change a show while somebody books it |
| `PressureIntegrationTest`, `RetryingLockProviderTest` | No free connection, also when a job ends, and admins who wait for a busy show |
| `WorkAfterCommitTest`, `LogIdIntegrationTest` | A server that stops during work after a commit, more work than places, the ID on each log line |
| `DatabaseUsersIntegrationTest` | What the application may do in the database, and a database that does not answer |
| `OldDataIntegrationTest` | What is deleted and what stays, one table that fails |
| `HiddenRowsIntegrationTest` | Refunds and late payments after theatre, screen, movie and show were deleted |
| `PaymentOpeningIntegrationTest` | Opening twice, at once, by somebody else, too late, with a silent Stripe |
| `BookingCleanupIntegrationTest`, `EndOfHoldIntegrationTest` | Holds that run out: each answer of Stripe, the 30 seconds, the extra 5 minutes |
| `PaymentFollowUpIntegrationTest` | Payments after a pause or a silent Stripe, and their late money |
| `SecondChargeIntegrationTest` | A second charge: repeated, at once, in every state of the booking, and when its refund fails |
| `PaymentAttemptIntegrationTest` | Each try to pay is stored once |
| `AdminRefundIntegrationTest` | What an admin is told, repeated and simultaneous requests, twelve refunds with ten connections |
| `RefundProcessingIntegrationTest` | Timeouts, lost servers, the 24 hours, alerts, one bad row among good ones |
| `RefundSettlementIntegrationTest` | Settling by hand: twice, against Stripe's messages, without a clear answer, later messages, with lost and won disputes |
| `WebhookIntegrationTest` | Messages about payments: twice, at once, unreadable, over a wrong amount, for a deleted customer |
| `DisputeIntegrationTest` | Disputes: every status, twice, in any order, without a payment, several for one payment, the reminder |
| `CodeLimitsIntegrationTest` | Who gets how many codes, a long queue of other mails, one address against all others |
| `RefundEventIntegrationTest` | Stripe's messages: twice, in any order, and a failure after a success |
| `MailIntegrationTest`, `MailDeliveryTest` | A mail server that is away, refuses or answers late, two senders at once, giving up |
| `CodeMailIntegrationTest`, `RegistrationIntegrationTest`, `ForgottenPasswordIntegrationTest` | Codes: each try has its own, late, twice, at once, and for an email without an account |
| `LeakedPasswordsTest`, `LeakedPasswordsAtLoginIntegrationTest`, `GoogleTokensTest` | Silent or strange answers of these services |
| `StripePaymentGatewayRefundTest`, `StripePaymentGatewayPaymentTest` | Which of Stripe's answers is a no, and which is unclear |
