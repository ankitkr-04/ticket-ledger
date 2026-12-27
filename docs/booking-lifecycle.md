# Booking lifecycle

How a seat is sold exactly once: the states, the steps between them, and the locks that protect them. Read this before you change anything about seats, bookings or payments.

## The idea

A booking is a record that is never deleted, only moved to another state. A seat has a status of its own (`AVAILABLE`, `HELD`, `SOLD`), so that one row per seat can be locked. **Whoever holds the lock on the seat row decides about the seat.** Everybody else waits, and then sees the new status.

Both change in the same transaction. If they ever disagree, the booking is right.

## From click to ticket

```mermaid
sequenceDiagram
    participant C as Client
    participant A as API
    participant DB as PostgreSQL
    participant S as Stripe
    C->>A: POST /bookings with Idempotency-Key
    A->>DB: insert the key, unless it exists
    A->>DB: lock the seat rows, ordered by ID
    alt every seat is AVAILABLE
        A->>DB: seats HELD, booking HELD, payment PENDING
        A-->>C: 201
    else a seat is taken
        A->>DB: roll back
        A-->>C: 409
    end
    Note over C,S: Paying at Stripe is not built yet, see the roadmap
    S->>A: signed webhook: payment succeeded
    A->>DB: lock payment, then booking
    A->>DB: payment SUCCESS, booking CONFIRMED, seats SOLD
    A-->>S: 200
```

**Holding** (`BookingCreationService`) is one transaction. A crash before the commit leaves nothing behind, and one after it is healed by the idempotency key: the client repeats and gets the stored answer. A lock is waited for at most 3 seconds, and the whole attempt is repeated up to 3 times. Then the client gets 503.

**Paying** (`BookingPaymentService`) starts with a webhook from Stripe. The booking may have moved on in the meantime:

| Booking is | A successful payment does this |
|---|---|
| `HELD` | Confirms it and marks the seats as sold |
| `EXPIRED` | Gives the seats back to this customer, see [late payments](failure-recovery.md#late-payments) |
| `SYSTEM_CANCELLED` | Refunds, because an earlier payer has the seats |
| Anything else | Records the payment and logs an error for a person to look at |

**Expiring** (`BookingCleanupScheduler`) runs every minute and looks at holds that ran out more than 30 seconds ago. If a Stripe payment is known, it asks Stripe first and expires only what was not paid.

## States of a booking

```mermaid
stateDiagram-v2
    [*] --> HELD
    HELD --> CONFIRMED: paid
    HELD --> EXPIRED: hold ran out, or showtime paused
    HELD --> SYSTEM_CANCELLED: earlier payer takes the seats
    EXPIRED --> CONFIRMED: paid late, seats taken back
    CONFIRMED --> SYSTEM_CANCELLED: earlier payer takes the seats
    SYSTEM_CANCELLED --> REFUND_REQUIRED_MANUAL: automatic refund failed
    CONFIRMED --> REFUND_INITIATED: admin refund
    REFUND_INITIATED --> REFUNDED: Stripe agreed
    REFUND_INITIATED --> CONFIRMED: Stripe not reached
    REFUND_INITIATED --> REFUND_FAILED: Stripe refused for good
```

`Booking.transitionTo` refuses every other step with an exception. The full list is in [BookingStatus](../src/main/java/com/ticketledger/domain/enums/BookingStatus.java).

| State | Seats | Money |
|---|---|---|
| `HELD` | Held | Not paid |
| `CONFIRMED` | Sold | Paid |
| `EXPIRED` | Released | Not paid, as far as we know |
| `SYSTEM_CANCELLED` | Belong to someone else | Refunded automatically if it was paid |
| `REFUND_INITIATED` | Still sold | Refund is running |
| `REFUNDED` | Released | Paid back |
| `REFUND_FAILED` | Still sold | **Needs a person** |
| `REFUND_REQUIRED_MANUAL` | Belong to someone else | **Needs a person: we owe this customer money** |

`CANCELLED`, `COMPLETED` and `REFUND_REQUIRED` exist in the list, but no code reaches them yet. They belong to features on the [roadmap](roadmap.md).

## States of the others

- **Payment:** `PENDING`, then `SUCCESS` or `FAILED`, then `REFUNDED` after an automatic refund. A `SUCCESS` is never taken back by a later webhook. After a refund by an admin the payment still says `SUCCESS`; that is a known gap.
- **Showtime:** `ACTIVE` or `PAUSED`. Only an active showtime that has not begun can be booked. `INACTIVE` is not used yet.

## Lock order

Two transactions that lock the same rows in a different order can wait for each other forever. So new code locks in this order, and skips what it does not need:

1. **Payment**
2. **Booking**
3. **Seats**, sorted by ID

Two older places differ: expiring a booking changes the payment after the booking, and taking seats back changes the other customer's booking after the seats. If one of them meets a webhook at the wrong moment, PostgreSQL ends one of the two transactions. Nothing is lost, because Stripe repeats the webhook and the job runs again a minute later. Fixing the order is on the [roadmap](roadmap.md#known-gaps).

And two rules that make the locks worth something:

- **Lock first, then look.** A status that was read before the lock may be old.
- **Never call Stripe or send email while seat rows are locked.** A slow answer would stop everybody who wants these seats. Publish an event and act after the commit instead.

PostgreSQL's `lock_timeout` of 3 seconds is set on each connection. A transaction that waits longer fails instead of hanging.
