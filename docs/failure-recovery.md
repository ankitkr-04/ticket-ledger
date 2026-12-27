# Failure recovery

What TicketLedger does when a client, a server, the network or Stripe fails. For developers who change these paths, and for whoever has to explain what happened to a booking.

Three promises hold in every case:

1. **The database decides.** A booking is confirmed when its row says so, not when an email was sent.
2. **Nobody loses a seat to a late payment.** Whoever has the seat when a hold is over keeps it. The late payer gets the money back.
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
| The payment succeeds after the hold ran out | [The seats if all are still free, otherwise the money back.](#late-payments) |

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
| **The server dies right before an automatic refund** | **Not covered yet.** The booking stays `REFUND_REQUIRED`. [How to find these.](operations.md#who-is-still-owed-money) |

### Around it

| What happens | What we do |
|---|---|
| Sending an email fails | The booking is not affected. The email is lost. |
| Several servers run the same job | A lock in the table `shedlock` lets one of them work. |
| A server dies while it runs a job | The lock ends after 10 minutes at most, and another server takes over. |

## Late payments

Anna holds a seat, pays slowly, and her hold runs out. The seat is released and Ben takes it. Then Stripe tells us that Anna has paid.

Ben keeps the seat, also if he only holds it and has not paid yet. Anna gets her seats only if nobody has taken any of them.

```mermaid
flowchart TD
    A[Anna's payment succeeds after her hold ran out] --> B[Lock the payment, her booking, the showtime, her seats]
    B --> C{Is the showtime on sale and every seat free?}
    C -->|Yes| D[Anna: CONFIRMED, seats SOLD]
    C -->|No| E[Anna: REFUND_REQUIRED]
    E -->|refund after the commit| F[Anna: REFUNDED]
    E -->|refund failed| G[Anna: REFUND_REQUIRED_MANUAL]
```

- **All or nothing:** if one of several seats is taken, Anna gets all of the money back and no seat.
- **Paused or begun:** the money always goes back, also if the seats are free.
- **The refund starts after the commit**, so a slow Stripe never keeps the seats locked.
- **Traces:** `system_cancellation_reason` of the booking says why, and the audit log has an entry `AUTO_RECLAMATION_CONFLICT`.

The 30 seconds that we wait after a hold ran out exist to make this rare. The reasons are in [decision 008](decisions/008_late_payments_never_displace.md).

## Where this is tested

| Test class | Covers |
|---|---|
| `ConcurrencyIntegrationTest` | Simultaneous bookings, repeated requests, lock timeouts |
| `SeatOwnershipIntegrationTest` | Late payments, seats during a refund, pausing against booking, the lock order, the database guard |
| `BookingCleanupIntegrationTest` | Holds that run out, asking Stripe first, the 30 seconds |
| `AdminReconciliationIntegrationTest` | Refunds that were interrupted |
| `StripePaymentGatewayRefundTest` | "Already refunded" |
