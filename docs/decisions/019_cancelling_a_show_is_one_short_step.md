# Decision 019: Cancelling a show is one short step, and a job pays everybody back

Decided on 2026-12-30. Builds on [decision 010](010_refunds_are_stored_and_repeated.md) and [decision 011](011_payments_are_closed_before_seats_are_freed.md).

## The question

A theatre has to cancel a show: the projector is broken. Up to 1000 seats are held or sold, some customers are paying at this moment, and some refunds are running already. All of them must get their money back, once. What happens in the request of the admin, and what happens later?

## The decision

1. **The request changes only the show.** One short transaction sets the state `CANCELLED`, the time and the reason, and writes the log.
2. **A job ends the bookings, each in its own transaction**, in the usual [lock order](../booking-lifecycle.md#lock-order). It starts right after the commit, and again every minute.
3. **`CANCELLED` is final.** Nothing about the show can be changed any more, and its screen is free for another one.
4. **A ticket of a cancelled show is never valid again.** If Stripe refuses the refund, a person has to pay.
5. When the job ends a booking, its seats are free and the customer gets a mail with the reason. Neither waits for the money.
6. It needs a reason, an `Idempotency-Key`, and a code of the authenticator app from the last 5 minutes.

## Why

- **Nobody waits for a full theatre.** The lock on the show is held for a moment, not for 1000 bookings.
- **The lock order stays the same.** Payments lock the payment first and the show later. A transaction that locks the show and then all its bookings goes the other way round, and the two can wait for each other.
- **A crash loses nothing.** The job keeps no list. It looks for bookings of cancelled shows that are still held or paid, so it goes on where it stopped, and running twice does no harm.
- **One bad booking does not stop the others.** It is tried again in the next run.
- **Final is simple to trust.** The job need not ask whether the show is still cancelled, and no customer hears "cancelled" and then "it takes place after all".
- **Other refunds make the ticket valid again when Stripe refuses.** Here that would be a ticket for nothing.

## What it costs

- For a moment, bookings of a cancelled show still look `CONFIRMED` or `HELD`. The answer to the admin says how many wait.
- An admin who cancels the wrong show cannot take it back, only plan a new one.
- The refunds go out 50 in a minute at most, so a full theatre takes a while.
- Two mails for each ticket can be more than the mail service takes in a day, see [operations](../operations.md#a-big-show-is-cancelled).

## Considered and not chosen

- **Everything in one transaction:** all or nothing sounds safe, but it locks up to 1000 bookings and payments at once, in the wrong order, and one bad row stops all of it.
- **Pausing the show first, and refunding each ticket by hand:** needs no new code, but it is slow, somebody is forgotten, and a refund that Stripe refuses leaves a valid ticket for a show that does not take place.

## How it is kept

`ShowtimeStatusService.cancel` changes the show, and `CancelledShowService` ends the bookings. A unique index allows one refund for each payment, unless Stripe refused it, and check constraints keep state, time and reason together. `ShowCancellationIntegrationTest` cancels a show with bookings in every state, lets one of them fail, and runs the job twice at once. `TicketCancellationIntegrationTest` lets the customer and the theatre cancel at the same moment.
