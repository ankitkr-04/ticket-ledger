# Failure recovery

What TicketLedger does when a client, a server, the network or Stripe fails. For developers who change these paths, and for whoever has to explain what happened to a booking.

Three promises hold in every case:

1. **The database decides.** A booking is confirmed when its row says so, not when an email was sent.
2. **The first payer gets the seat.** Also when the payment arrives late and the seat was sold again.
3. **Money we owe stays visible.** A refund that failed is stored as a state and an audit entry, not only as a line in a log.

## What can go wrong

### While seats are held

| What happens | What we do |
|---|---|
| Two people want the same seat | The seat rows are locked. One gets 201, the others 409. |
| A lock takes longer than 3 seconds, or a deadlock | Up to 3 retries with growing pauses, then 503. The client repeats with the same key. |
| The server dies before the commit | PostgreSQL rolls back. Nothing was held. |
| The server dies after the commit, before the answer | The client repeats with the same key and gets the stored answer. |
| The same request arrives twice at once | The second waits for the first and gets the same answer. |

### While the customer pays

| What happens | What we do |
|---|---|
| The customer leaves | The hold runs out, and a job releases the seats 30 to 90 seconds later. |
| The payment fails | The hold stays until it runs out. |
| The webhook never arrives | The job asks Stripe before it expires a booking, and confirms it if it was paid. See the note below. |
| The webhook arrives twice | The payment row is locked, and a payment that already succeeded is left alone. |
| "Failed" arrives after "succeeded" | It is ignored. |
| The payment succeeds after the hold ran out | [The first payer gets the seats back.](#late-payments) |

> The job can only ask Stripe about payments whose Stripe ID we know. That ID is stored when a webhook arrives, because [opening a payment](roadmap.md#1-pay-for-a-booking) is not built yet. Until then a lost webhook is not noticed.

### While money goes back

| What happens | What we do |
|---|---|
| Stripe cannot be reached during an admin refund | The booking goes back to `CONFIRMED`, the audit entry says `FAILED`, the admin gets 502 and can repeat it. |
| Stripe refuses an admin refund | The same: back to `CONFIRMED`. |
| The server dies between our first commit and Stripe's answer | A job finds the open audit entry after a minute and repeats the call with the **same Stripe idempotency key**, so nothing is paid twice. |
| Stripe says "already refunded" | We count it as success. |
| Stripe refuses during the job's repeat | `REFUND_FAILED`, audit entry `PERMANENT_FAILURE`, message to the admin. |
| An automatic refund fails | `REFUND_REQUIRED_MANUAL` and an audit entry. A person has to pay it back. |
| **The server dies right before an automatic refund** | **Not covered yet.** The booking stays `SYSTEM_CANCELLED` with a payment in `SUCCESS`. [How to find these.](operations.md#who-is-still-owed-money) |

### Around it

| What happens | What we do |
|---|---|
| Sending an email fails | The booking is not affected. The email is lost. |
| Several servers run the same job | A lock in the table `shedlock` lets one of them work. |
| A server dies while it runs a job | The lock ends after 10 minutes at most, and another server takes over. |

## Late payments

Anna holds a seat, pays slowly, and her hold runs out. The seat is released and Ben takes it. Then Stripe tells us that Anna has paid.

Someone has to lose, and it is Ben: Anna paid for an offer that we made to her first. Both changes happen in one transaction, so there is no moment in which the seat belongs to nobody or to both.

```mermaid
flowchart TD
    A[Anna's payment succeeds after her hold ran out] --> B[Lock Anna's booking and the seats]
    B --> C{Does someone else have the seats?}
    C -->|No| G[Anna: CONFIRMED, seats SOLD]
    C -->|Ben only holds them| D[Ben: SYSTEM_CANCELLED]
    C -->|Ben has paid| E[Ben: SYSTEM_CANCELLED, refund after the commit]
    D --> G
    E --> G
```

- **Ben has paid:** the refund starts after the commit, so a slow Stripe never keeps the seats locked. If it fails, his booking becomes `REFUND_REQUIRED_MANUAL`.
- **Ben is still paying:** there is nothing to refund yet. If his payment succeeds later, the webhook sees `SYSTEM_CANCELLED` and refunds it.
- **Several seats:** Anna gets all of hers back. Everybody who has one of them is cancelled with their whole booking.
- **Traces:** Ben's booking names Anna's in `displaced_by_booking_id`, and the audit log has an entry `AUTO_RECLAMATION_CONFLICT`.

The 30 seconds that we wait after a hold ran out exist to make this rare. Why Anna wins and not Ben is explained in [decision 007](decisions/007_reclamation_and_lock_strategy.md).

## Where this is tested

| Test class | Covers |
|---|---|
| `ConcurrencyIntegrationTest` | Simultaneous bookings, repeated requests, lock timeouts |
| `BookingReclamationIntegrationTest` | Late payments, displaced customers, failed refunds, the 30 seconds |
| `AdminReconciliationIntegrationTest` | Refunds that were interrupted |
| `StripePaymentGatewayRefundTest` | "Already refunded" |
