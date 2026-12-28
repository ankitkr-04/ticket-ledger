# Decision 011: A payment is closed before its seats are freed

Decided on 2026-12-28. Completes [decision 008](008_late_payments_never_displace.md), which says what happens to late money. This one makes late money rare. Shortens the hold from 15 to 10 minutes.

## The question

Stripe never closes a payment by itself. If a hold ends and we only free the seat, the customer can still pay days later, for a seat that somebody else has. But if we wait for a clear answer, a customer who left during the check of the bank blocks the seat for ever. When is a seat free?

## The decision

1. **The payment is opened with a call of its own**, `POST /bookings/{id}/payment`. A booking has one payment, and that has one idempotency key for ever.
2. **At the end of the hold we ask the provider, close the payment, and only then free the seat.**
3. **Up to 5 extra minutes**, only while a bank checks or the provider is silent. Counted from the end of the hold, and never beyond the start of the show. Then the seat is free whatever the answer is.
4. **We keep asking** about each payment that is neither paid nor surely closed, with pauses up to an hour, without an end.
5. Shared code knows five answers: open, running, paid, closed, unknown. What Stripe calls them stays in Stripe's package.

## Why

- **An own call:** holding seats stays one short transaction that needs no provider. If Stripe is down, the customer keeps the seats and tries again. The call can be repeated after a declined card or a closed tab.
- **Close first:** a successful cancellation is the only proof that no money can come. A look alone is old in the next second.
- **Look before closing:** closing would also end a check of the bank that is about to succeed. In India almost every payment has such a check.
- **An end after 5 minutes:** the next customer waits for this seat. Late money is not lost, because decision 008 handles it.
- **Never give up:** closing is a help, not the promise. A provider can be silent for hours, and others may not be able to close a payment at all. A payment that we forget is money that we keep without a ticket.
- **No fixed key for the cancel call:** Stripe stores the answer to a key for 24 hours, also an error 500, and would repeat it each time. Cancelling twice does no harm, so the key would protect nothing.

## What it costs

- A seat can stay blocked for about 16 minutes instead of 11: the hold, the extra time and the pause between two runs of the job.
- During the extra minutes a booking is `HELD` with an end in the past. Clients have to show "confirming".
- Up to three calls to the provider at the end of each hold that was opened, and one more job.

## Considered and not chosen

- **Opening the payment together with the booking:** one call less for the client, but a slow Stripe would make holding seats slow, and a failed one would need a second way to open it anyway.
- **Extending the hold while the bank checks:** a countdown that starts again is not allowed in India, and could be repeated without end.
- **Waiting until the answer is clear:** one abandoned check of a bank blocks the seat for ever.
- **Freeing the seat first and closing later:** the next customer would sometimes pay for a seat whose first payment succeeds a second later. Both are right, and one is refunded.
- **Only authorising the money and taking it after the seat check:** no refund for late money, but one more step that can fail, and Stripe does not confirm it for India.

## How it is kept

`BookingCleanupScheduler` ends the holds and `PaymentFollowUpScheduler` asks about the rest. `closed_at` is only set when the provider says so. The tests named in [failure recovery](../failure-recovery.md#where-this-is-tested) give each of the five answers before and after the extra minutes.
