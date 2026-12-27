# Decision 010: Refunds are stored first and repeated until the answer is clear

Decided on 2026-12-27. Completes [decision 008](008_late_payments_never_displace.md), which needs refunds that can be trusted. The answers to the admin follow [decision 009](009_shape_of_answers_and_errors.md). Replaces the refund part of [architecture 009](../architecture/009_admin_failure_modes.md).

## The question

We ask Stripe to pay money back and get no answer, or "pending", or our server stops in between. Does the customer have the money? If we guess "no", they may have the money and the ticket. If we guess "yes", they may have neither.

## The decision

1. **A refund is a row in the database**, saved together with the booking status before Stripe is asked. Request, message from Stripe and job all work on this row, one at a time.
2. **We never guess.** Paid is only what Stripe calls `succeeded`. Refused is only a clear no (400, 402, 404). Everything else is unclear.
3. **Look first, then send.** Each attempt asks Stripe for the refunds of the payment and sends one only if there is none, always with the same idempotency key. From 23 hours after the first call we only look.
4. **The admin gets 200** when the refund is finished, and **202** while it is not.
5. **If Stripe clearly refuses an admin's refund, the ticket is valid again** and the admin is told. If the seats are already given back, or the show began meanwhile, a person decides.
6. **An unclear refund is repeated for 24 hours** with growing pauses. Then a person is told.
7. A refund that Stripe has accepted stays open for as long as Stripe needs, up to 45 days. A person is told after a day.

## Why

- Stripe's keys are safe for 24 hours only, and a stored error 500 is repeated as it was. So a repeat alone does not show whether the money went out; the list of refunds does.
- A new key after an error could pay twice: Stripe does not document whether a refund that is still pending already counts against the paid amount.
- A refund that succeeded can fail up to 30 days later, for example because the card was closed. So Stripe's messages are read also after the end.
- A row can be counted, alerted on and repeated. A task that starts after the commit is gone when the server stops.

## What it costs

- An admin sometimes gets "in progress" and has to look again.
- One more call to Stripe for each attempt.
- The seats of an admin's refund stay sold until the money is paid back, and the showtime cannot be paused until then. With an empty Stripe balance that can take weeks.
- Some cases end with a person, who pays in Stripe's dashboard. That is slower than guessing, but nobody pays twice.

## Considered and not chosen

- **Free the seats at once:** good for sales, but if the refund fails, the seat may be gone and the customer has neither.
- **A new key after a stored error:** ends more cases without a person, but can pay twice.
- **Only Stripe's messages, without a job:** a lost message would leave the refund open forever.
- **A message queue:** repeats for us, but is one more system, and the row is needed anyway.

## How it is kept

A unique index allows one refund for each payment, unless Stripe refused it. `RefundLedger` is the only code that changes a refund; `RefundProcessor` calls Stripe between two transactions. The tests named in [failure recovery](../failure-recovery.md#where-this-is-tested) stop the server, lose answers and send Stripe's messages twice and in the wrong order.
