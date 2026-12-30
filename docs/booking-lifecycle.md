# Booking lifecycle

How a seat is sold exactly once: the states, the steps between them, and the locks that protect them. Read this before you change anything about seats, bookings or payments.

## The idea

A booking is a record that is never deleted, only moved to another state. A seat has a status of its own (`AVAILABLE`, `HELD`, `SOLD`), so that one row per seat can be locked. **Whoever holds the lock on the seat row decides about the seat.** Everybody else waits, and then sees the new status.

Both change in the same transaction. Which booking has a seat is written in `booking_seats`: the row without `released_at` is the owner, and the database allows only one for each seat.

## From click to ticket

```mermaid
sequenceDiagram
    participant C as Client
    participant A as API
    participant DB as PostgreSQL
    participant S as Stripe
    C->>A: POST /bookings with Idempotency-Key
    A->>DB: insert the key, unless it exists
    A->>DB: lock the showtime (shared), then the seat rows, ordered by ID
    alt every seat is AVAILABLE
        A->>DB: seats HELD, booking HELD, payment PENDING
        A-->>C: 201
    else a seat is taken
        A->>DB: roll back
        A-->>C: 409
    end
    C->>A: POST /bookings/{id}/payment
    A->>DB: is it the caller's booking, and does the hold run?
    A->>S: open the payment, with a key that never changes
    A->>DB: store its ID, and check the hold again
    A-->>C: 200 with the client secret
    C->>S: the customer pays
    S->>A: signed webhook: payment succeeded
    A->>DB: insert the event, unless it exists
    A->>DB: lock payment, then booking
    A->>DB: payment SUCCESS, booking CONFIRMED, seats SOLD
    A-->>S: 200
    C->>A: GET /bookings/{id}
    A-->>C: CONFIRMED
```

**Holding** (`BookingCreationService`) is one transaction. A crash before the commit leaves nothing behind, and one after it is healed by the idempotency key: the client repeats and gets the stored answer. A lock is waited for at most 3 seconds, and the whole attempt is repeated up to 3 times. Then the client gets 503.

**Opening the payment** (`PaymentOpeningService`) asks Stripe between two transactions, so no lock waits for Stripe. A booking has one payment, and that has one idempotency key for ever: opening again returns the same payment. If the hold ends while Stripe is still answering, we keep the ID and answer 409, and a job closes the payment.

**Paying** (`BookingPaymentService`) starts with a webhook from Stripe. The booking may have moved on in the meantime:

| Booking is | A successful payment does this |
|---|---|
| `HELD` | Confirms it and marks the seats as sold. If the hold is over and the show has begun, it refunds |
| `EXPIRED` | Gives the seats back if all are still free, otherwise refunds, see [late payments](failure-recovery.md#late-payments) |
| Anything else | Records the payment and tells a person |

Before that, two checks for `HELD` and `EXPIRED`: if the amount or the currency is not what we asked for, or if the customer's account is deleted, there is no ticket. The seats are released, and the money goes back: [by a person](operations.md#a-message-about-a-payment-needs-a-person) in the first case, by itself in the second. The cleanup job goes the same way when it learns from Stripe that a booking was paid.

If the message is about another payment than the one we opened, the customer was charged twice. That money goes back by itself, and [neither the booking nor its seats change](failure-recovery.md#charged-twice).

**Expiring** (`BookingCleanupScheduler`) runs every minute and looks at holds that ran out more than 30 seconds ago. A payment that was never opened needs no question. Otherwise the seats become free only after we have asked the provider:

| The payment is | What happens |
|---|---|
| Paid | The same as after a webhook |
| Closed: no money can come any more | The booking expires |
| Open: nobody is paying | We close it, and then act on that answer |
| Running (the bank checks), or no clear answer | The seats wait, at most 5 minutes from the end of the hold and never beyond the start of the show. Then we try to close it, and the booking expires whatever the answer is |

`locked_until` never changes. During the extra minutes the booking is still `HELD`, with an end in the past.

**Following up** (`PaymentFollowUpScheduler`) asks about each payment that is neither paid nor closed although its booking is not `HELD` any more, for example after a pause or while the provider was silent. The pauses grow up to an hour, and it [never gives up](decisions/011_payments_are_closed_before_seats_are_freed.md).

## States of a booking

```mermaid
stateDiagram-v2
    [*] --> HELD
    HELD --> CONFIRMED: paid
    HELD --> EXPIRED: hold ran out, or showtime paused
    EXPIRED --> CONFIRMED: paid late, seats still free
    EXPIRED --> REFUND_REQUIRED: paid, but no ticket
    REFUND_REQUIRED --> REFUNDED: paid back
    REFUND_REQUIRED --> REFUND_REQUIRED_MANUAL: refused, unclear for a day, or a wrong amount
    CONFIRMED --> REFUND_INITIATED: admin refund
    REFUND_INITIATED --> REFUNDED: paid back
    REFUND_INITIATED --> CONFIRMED: Stripe refused
    REFUND_INITIATED --> REFUND_FAILED: unclear for a day, or the show began
    REFUNDED --> REFUND_REQUIRED_MANUAL: the money came back to us
    REFUND_FAILED --> REFUNDED: a person paid it back
    REFUND_REQUIRED_MANUAL --> REFUNDED: a person paid it back
```

`Booking.transitionTo` refuses every other step with an exception. The full list is in [BookingStatus](../src/main/java/com/ticketledger/domain/enums/BookingStatus.java).

| State | Seats | Money |
|---|---|---|
| `HELD` | Held | Not paid |
| `CONFIRMED` | Sold | Paid |
| `EXPIRED` | Released | Not paid, as far as we know |
| `REFUND_REQUIRED` | Released | Paid too late, or the account is deleted; the automatic refund is on its way |
| `REFUND_INITIATED` | Still sold | Refund is running, which can take weeks if Stripe has to wait for our money |
| `REFUNDED` | Released | Paid back |
| `REFUND_FAILED` | Still sold | **Needs a person** |
| `REFUND_REQUIRED_MANUAL` | Released | **Needs a person: we owe this customer money** |

A refund that Stripe refuses puts the booking back to what it was before. `confirmed_at`, `completed_at` and `cancelled_at` are set by the step that they are named after, and a refused refund does not change them.

`CANCELLED`, `COMPLETED` and `SYSTEM_CANCELLED` exist in the list, but no code reaches them. The first two belong to features on the [roadmap](roadmap.md).

## States of the others

- **Payment:** `PENDING`, then `SUCCESS` or `FAILED`, then `REFUNDED`. A later message about the payment never takes a `SUCCESS` back. If a refund comes back to us, `REFUNDED` becomes `SUCCESS` again. `FAILED` is not the end, because the customer can try again; only `closed_at` says that no money can come any more.
- **Refund:** a row of its own in `refunds`, see [failure recovery](failure-recovery.md#while-money-goes-back).
- **Showtime:** `ACTIVE` or `PAUSED`. Only an active showtime that has not begun can be booked. It cannot be paused while tickets are sold or a refund by an admin is not finished, because the ticket is valid again if the refund is refused. `INACTIVE` is not used yet.

## Lock order

Two transactions that lock the same rows in a different order can wait for each other forever. So new code locks in this order, and skips what it does not need:

1. **Webhook event**, only when a provider calls. Nothing else ever locks this row.
2. **Payment**, several of one booking sorted by ID
3. **Booking**
4. **Refund**, when its result is saved. Reserving a refund for one attempt locks only this row and nothing after it.
5. **Showtime**, shared: many bookings hold this lock together, and it only keeps an admin from pausing in between
6. **Seats**, sorted by ID

Pausing a showtime starts with the showtime, now alone, and then takes its held bookings and their seats. New holds wait for it or finish before it. One rare collision is left: a hold runs out and is paid late in the same moment in which an admin pauses the show. PostgreSQL then ends one of the two, and Stripe or the admin repeats it.

And two rules that make the locks worth something:

- **Lock first, then look.** A status that was read before the lock may be old.
- **Never call Stripe or send email while seat rows are locked.** A slow answer would stop everybody who wants these seats. Publish an event and act after the commit instead. A mail is only [saved in the transaction](failure-recovery.md#while-a-mail-goes-out) and sent afterwards.

PostgreSQL's `lock_timeout` of 3 seconds is set on each connection. A transaction that waits longer fails instead of hanging.
