# Booking lifecycle

How a seat is sold exactly once: the states, the steps between them, and the locks that protect them. Read this before you change anything about seats, bookings or payments.

## The idea

A booking is a record that is never deleted, only moved to another state. A seat has a status of its own (`AVAILABLE`, `HELD`, `SOLD`, or `BLOCKED` if the theatre does not sell it), so that one row per seat can be locked. **Whoever holds the lock on the seat row decides about the seat.** Everybody else waits, and then sees the new status.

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
    A->>DB: lock the customer in this show, the showtime (shared), then the seat rows, ordered by ID
    alt every seat is AVAILABLE, and start and price are what the customer saw
        A->>DB: seats HELD, booking HELD, payment PENDING
        A-->>C: 201
    else a seat is taken, or something has changed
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

**Holding** (`BookingCreationService`) is one transaction. Besides the seats it checks:

- **What the customer saw.** The request names the total and the start. If one of them is different now, nothing is held, so nobody pays another price or comes at the wrong time. The prices are those of the show, which has [copies of its own](decisions/017_a_show_copies_its_seats_and_prices.md); `booking_seats` keeps what this customer was told.
- **One unpaid booking for each customer and show**, and not more seats than the theatre allows, held and paid ones together. Otherwise one person could hold half of a show for nothing. A refund that is running still counts, because the ticket is valid again if Stripe refuses. So does a `REFUND_FAILED`, because its seats are still sold.

The hold lasts 10 minutes (`ticketledger.booking.hold-duration`), or as long as the show says (`showtimes.hold_minutes`, 5 to 15). A change counts for new holds only.

A crash before the commit leaves nothing behind, and one after it is healed by the idempotency key: the client repeats and gets the stored answer. A lock is waited for at most 3 seconds, and the whole attempt is repeated up to 3 times. Then the client gets 503.

**Opening the payment** (`PaymentOpeningService`) asks Stripe between two transactions, so no lock waits for Stripe. A booking has one payment, and that has one idempotency key for ever: opening again returns the same payment. If the hold ends while Stripe is still answering, we keep the ID and answer 409, and a job closes the payment.

**Paying** (`BookingPaymentService`) starts with a webhook from Stripe. The booking may have moved on in the meantime:

| Booking is | A successful payment does this |
|---|---|
| `HELD` | Confirms it and marks the seats as sold. If the hold is over and the show has begun, it refunds |
| `EXPIRED` | Gives the seats back if all are still free, otherwise refunds, see [late payments](failure-recovery.md#late-payments) |
| `CANCELLED` | Refunds, and the seats stay with whoever has them now |
| Any of these, and the show is cancelled | Refunds |
| Anything else | Records the payment and tells a person |

Before that, two checks for `HELD`, `EXPIRED` and `CANCELLED`: if the amount or the currency is not what we asked for, or if the customer's account is deleted, there is no ticket. The seats are released if they were still held, and the money goes back: [by a person](operations.md#a-message-about-a-payment-needs-a-person) in the first case, by itself in the second. The cleanup job goes the same way when it learns from Stripe that a booking was paid.

If the message is about another payment than the one we opened, the customer was charged twice. That money goes back by itself, and [neither the booking nor its seats change](failure-recovery.md#charged-twice).

**Cancelling a ticket** (`BookingCancellationService`) is possible until the limit of the theatre (`theaters.cancel_before`, otherwise 3 hours before the start). The limit is checked under the locks. The booking becomes `REFUND_INITIATED`, a refund of the kind `CUSTOMER` over the full amount is saved, and Stripe is asked after the commit. The seats stay sold until the money is paid back. If Stripe refuses, the ticket is valid again and the customer gets a mail that says so. As soon as one person of the booking has come in, the customer cannot cancel any more.

**Cancelling a hold** (the same service) gives back seats that are not paid. If the payment was opened, it is closed at the provider first, between two transactions:

| The provider says | What happens |
|---|---|
| Closed, or the payment was never opened | The booking is `CANCELLED`, and the seats are free |
| Paid | The booking is confirmed, and the customer is told that it cannot be cancelled |
| Anything else, or nothing | Nothing changes, and the customer gets 503. Money could still come, so the seats stay held |

Unlike the job below, it closes the payment without looking first, also while a bank is checking: the customer has said that they do not want to pay. The second transaction checks the booking again, because a webhook or the job can be faster. If the payment is opened in the same moment in another window, that window gets no secret to pay with, and a job closes the payment.

**Tickets** (`TicketCodes`) are made in the transaction that confirms the booking: [one code for each seat](decisions/020_each_seat_has_its_own_ticket_code.md), in `booking_seats.ticket_code`. A code never changes. Whether it opens the door is not written next to it, but follows from the booking: it has to be `CONFIRMED` or `COMPLETED`, and the show not cancelled. So a ticket stops being valid in the moment in which a refund begins, and if Stripe refuses the refund, the same code is valid again.

**Coming in** (`CheckInService`) takes a code of the right theatre, from one hour before the start (`ticketledger.cinema.check-in-opens`) until the end of the show. It saves when somebody came in and which admin was at the door, and it works once for each code. The status of the booking does not change. An entry changes what is possible afterwards:

| Who | After an entry with any ticket of the booking |
|---|---|
| The customer | Cannot cancel |
| An admin | Can still refund, but has to confirm this warning by its own name, `understoodCheckIn`, next to `understood`. Somebody can come in after the admin has read another warning |
| The others of the group | Come in with their own codes |

**After the show** (`BookingCompletionScheduler`), a job looks every minute for `CONFIRMED` bookings of shows that are over, and makes them `COMPLETED`, each in a transaction of its own. It does not matter whether anybody came. It leaves cancelled shows and bookings with a refund alone. If such a refund is refused, the booking can be `CONFIRMED` again, and the next run completes it.

**Expiring** (`BookingCleanupScheduler`) runs every minute and looks at holds that ran out more than 30 seconds ago. A payment that was never opened needs no question. Otherwise the seats become free only after we have asked the provider:

| The payment is | What happens |
|---|---|
| Paid | The same as after a webhook |
| Closed: no money can come any more | The booking expires |
| Open: nobody is paying | We close it, and then act on that answer |
| Running (the bank checks), or no clear answer | The seats wait, at most 5 minutes from the end of the hold and never beyond the start of the show. Then we try to close it, and the booking expires whatever the answer is |

`locked_until` never changes. During the extra minutes the booking is still `HELD`, with an end in the past.

**Cancelling a show** (`ShowtimeStatusService`) is one short transaction: the show gets the state `CANCELLED`, the time and the reason, and nothing else changes. Then `CancelledShowService` ends the bookings, each in a transaction of its own ([why](decisions/019_cancelling_a_show_is_one_short_step.md)):

| Booking is | What happens |
|---|---|
| `HELD` | It expires, and the seats are free. The follow-up job closes the payment, and money that still comes goes back |
| `CONFIRMED` | `REFUND_REQUIRED`: a refund of the kind `SHOW_CANCELLED`, the seats are free, and a mail tells the customer, with our sentence for the reason |
| `REFUND_INITIATED` | Its refund goes on. If Stripe refuses it, a person has to act, because the ticket cannot be valid again |

This starts right after the commit. A job continues every minute with whatever is left, for example after a crash. The refunds are sent by the refund job, 50 in a minute at most.

**Following up** (`PaymentFollowUpScheduler`) asks about each payment that is neither paid nor closed although its booking is not `HELD` any more, for example after a pause or while the provider was silent. The pauses grow up to an hour, and it [never gives up](decisions/011_payments_are_closed_before_seats_are_freed.md).

## States of a booking

```mermaid
stateDiagram-v2
    [*] --> HELD
    HELD --> CONFIRMED: paid
    HELD --> EXPIRED: hold ran out, or showtime paused
    HELD --> CANCELLED: the customer gives the seats back
    EXPIRED --> CONFIRMED: paid late, seats still free
    EXPIRED --> REFUND_REQUIRED: paid, but no ticket
    CANCELLED --> REFUND_REQUIRED: paid all the same
    REFUND_REQUIRED --> REFUNDED: paid back
    REFUND_REQUIRED --> REFUND_REQUIRED_MANUAL: refused, unclear for a day, or a wrong amount
    CONFIRMED --> REFUND_INITIATED: cancelled by the customer, or admin refund
    CONFIRMED --> REFUND_REQUIRED: the show is cancelled
    CONFIRMED --> COMPLETED: the show is over
    COMPLETED --> REFUND_INITIATED: admin refund
    REFUND_INITIATED --> REFUNDED: paid back
    REFUND_INITIATED --> CONFIRMED: Stripe refused
    REFUND_INITIATED --> COMPLETED: Stripe refused, and it was completed before
    REFUND_INITIATED --> REFUND_FAILED: unclear for a day, or refused after the show began or was cancelled
    REFUNDED --> REFUND_REQUIRED_MANUAL: the money came back to us, or a dispute is won after all
    REFUND_FAILED --> REFUNDED: a person paid it back
    REFUND_REQUIRED_MANUAL --> REFUNDED: a person paid it back
    CONFIRMED --> CANCELLED: not used
    CANCELLED --> REFUND_REQUIRED_MANUAL: not used
    COMPLETED --> REFUND_REQUIRED: not used
    SYSTEM_CANCELLED --> REFUND_REQUIRED_MANUAL: not used
```

`Booking.transitionTo` refuses every other step with an exception. The drawing has the same steps as [BookingStatus](../src/main/java/com/ticketledger/domain/enums/BookingStatus.java), also those that are allowed but that no code takes yet.

| State | Seats | Money |
|---|---|---|
| `HELD` | Held | Not paid |
| `CONFIRMED` | Sold | Paid. The tickets are valid |
| `COMPLETED` | Still sold | Paid, and the show is over. An admin can still refund it |
| `EXPIRED` | Released | Not paid, as far as we know |
| `CANCELLED` | Released | Given back before paying. If money comes all the same, it goes back |
| `REFUND_REQUIRED` | Released | Paid too late or after a cancel, the account is deleted, or the show is cancelled; the automatic refund is on its way |
| `REFUND_INITIATED` | Still sold | Refund is running, which can take weeks if Stripe has to wait for our money |
| `REFUNDED` | Released | Paid back |
| `REFUND_FAILED` | Still sold | **Needs a person** |
| `REFUND_REQUIRED_MANUAL` | Released | **Needs a person: we owe this customer money** |

A refund that Stripe refuses puts the booking back to what it was before. `confirmed_at`, `completed_at` and `cancelled_at` are set by the step that they are named after, and a refused refund does not change them.

A ticket that its customer cancels never becomes `CANCELLED`; that state is only for seats that were not paid. No code reaches `SYSTEM_CANCELLED`.

## States of the others

- **Payment:** `PENDING`, then `SUCCESS` or `FAILED`, then `REFUNDED`. A later message about the payment never takes a `SUCCESS` back. If a refund comes back to us, or the dispute that closed it is won, `REFUNDED` becomes `SUCCESS` again. `FAILED` is not the end, because the customer can try again; only `closed_at` says that no money can come any more.
- **Refund:** a row of its own in `refunds`, see [failure recovery](failure-recovery.md#while-money-goes-back).
- **Dispute:** open until it is `WON`, `LOST`, `PREVENTED` or `INQUIRY_CLOSED`, and none of these is final: a lost one can still be won. It changes no booking, except that a finished refund [waits for a person again](failure-recovery.md#while-a-customer-disputes-a-payment).
- **Showtime:** `DRAFT`, then `ACTIVE`, which can change to `PAUSED` and back. Only admins see a draft. A draft or a paused show goes on sale when each of its seat types has a price and it has not begun. `CANCELLED` is final: an active or paused show can get there until its end, and then nothing about it changes any more, but its screen is free for another show. A draft is deleted instead. Only an active showtime that has not begun can be booked. Its movie and its start can change only while there is no booking, not even one that has ended, because a late payment must find the show that the customer chose. It cannot be paused while tickets are sold, or while the refund of a ticket is running or needs a person (`REFUND_FAILED`): the ticket can be valid again, and its seats are still sold.
- **Seat:** `AVAILABLE`, `HELD` and `SOLD` follow the booking. An admin can make a free seat `BLOCKED` and free again. A blocked seat belongs to no booking, and customers see it as sold. If its former customer pays late, they get the money back, and it stays blocked.

## Lock order

Two transactions that lock the same rows in a different order can wait for each other forever. So new code locks in this order, and skips what it does not need.

**Bookings and money:**

1. **Webhook event**, only when a provider calls. Nothing else ever locks this row.
2. **Payment**, several of one booking sorted by ID
3. **Booking**
4. **Refund**, when its result is saved. Reserving a refund for one attempt locks only this row and nothing after it.
5. **User**, only where a payment could become a ticket, with `FOR SHARE`. It waits for somebody who deletes the account, and for a login of the same person. The weaker `FOR KEY SHARE` is not enough: PostgreSQL 19 can give it beside `FOR UPDATE` if a login was on the row just before
6. **Showtime**, shared: many bookings hold this lock together, and it only keeps an admin from pausing, changing or cancelling the show in between
7. **Seats**, sorted by ID

A **dispute** is locked after payment, booking and refund, and nothing after it. Whoever holds the payment can rely on its disputes, because each new or changed one waits for the payment.

| Who | Locks |
|---|---|
| Somebody comes in | Booking, showtime (shared), then the row of this ticket in `booking_seats`. So an entry and a refund come one after the other, and the show is not cancelled in between |
| The job completes a booking | Booking, showtime (shared) |
| A customer cancels a ticket | Payment, booking, showtime (shared). No seats, because they stay sold |
| Stripe refuses a refund | Payment, booking, refund, showtime (shared), so that the show cannot be cancelled while the ticket becomes valid again |
| The job ends a booking of a cancelled show | Payment, booking, seats. It need not lock the show, because its state is final |
| The owner settles a refund by hand | Payment, booking, refund, seats |
| A message about a dispute | Webhook event, payment, booking, refund, dispute |

Creating a booking has no row to lock before the first one exists. So it locks its idempotency key, then a number made of the customer and the show (`pg_advisory_xact_lock`), then the queue of the show, the showtime and the seats. Two requests of one customer for one show come one after the other, and the second one finds the booking of the first. The unique index `uq_bookings_one_hold` would refuse it anyway.

**Work in a theatre** (`CinemaLocks`):

1. **Theatre**, shared by whoever works below it, so that it cannot be deleted in the meantime
2. **Screen**
3. **Seat types**, sorted by ID
4. **Movie**
5. **Queue of the show**, directly before the showtime, see below
6. **Showtime**, alone: it waits for all bookings that have begun, and stops others. So a show is either booked or moved, and a booking has all old prices or all new ones
7. **Seats**, sorted by ID

**The queue** is a second lock for each show, and a fair one (`queueForBooking`, `queueAsAdmin`). PostgreSQL gives the shared lock on the showtime also to bookings that come while an admin waits, so at a very busy show the admin would wait as long as people book. New bookings share the queue and an admin takes it alone; whoever comes after the admin waits behind them. Payments, cancels and entries must not wait there: they have locked a booking already, and the admin may wait for it.

Bookings begin at the queue, so a change of a seat plan or a price list never makes a customer wait. Two shows that overlap on one screen are refused by PostgreSQL; the lock on the screen only makes them come one after the other.

Cancelling a show locks the theatre (shared), then the queue and the showtime (both alone), and no booking. That is why it cannot collide with payments, however many tickets are sold.

Pausing a showtime starts with its queue and the showtime, both alone, and then takes its held bookings and their seats. New holds wait for it or finish before it. One rare collision is left: a hold runs out and is paid late in the same moment in which an admin pauses the show. PostgreSQL then ends one of the two. The pause tries again by itself, and Stripe sends its message again.

**Deleting an account** (`AccountDeletion`) locks the unused codes of the account, then the user with `FOR UPDATE`, and only then looks at the bookings. This must be its first lock on the user, for the same reason. No booking and no ticket can be added until it ends: a payment takes the lock on the user from the list above, and a new booking has a weaker one through its idempotency key, because PostgreSQL locks a row that another one points to. Whoever comes second sees what the first one did: either the account stays because of the ticket, or the money goes back.

And two rules that make the locks worth something:

- **Lock first, then look.** A status that was read before the lock may be old.
- **Never call Stripe or send email while seat rows are locked.** A slow answer would stop everybody who wants these seats. Publish an event and act after the commit instead. A mail is only [saved in the transaction](failure-recovery.md#while-a-mail-goes-out) and sent afterwards.

PostgreSQL's `lock_timeout` of 3 seconds is set on each connection. A transaction that waits longer fails instead of hanging. Booking, pausing, cancelling a show and new prices then begin again, up to three times.
