# Decision 008: A late payment never takes a seat from anybody

Decided on 2026-12-27. Replaces the "original payer priority" of [decision 007](007_reclamation_and_lock_strategy.md). The rest of 007 (buffer of 30 seconds, asking Stripe before a hold ends) still holds.

## The question

Anna holds a seat, pays slowly, and her hold runs out. Ben takes the seat. Then Stripe tells us that Anna has paid. Who gets the seat?

## The decision

1. **Whoever has the seat now keeps it**, with a ticket or with a running hold.
2. Anna gets her seats back only if **all** of them are still free. Otherwise she gets the full amount back.
3. If the showtime is paused or has begun, she always gets the money back.

## Why

- The hold has an end, and we show it. Ben did nothing wrong, and he may already sit in the cinema.
- The old rule took seats away from people who had paid. It also had a hole: somebody who paid an old booking days later could push a ticket holder out on purpose.
- Taking seats away needed locks on the bookings of several customers. That code sold a seat twice when a refund was running, and left seats blocked when the bookings shared only some of them.

## What it costs

- Anna is refunded although she paid. If Ben then does not pay, the seat is free again, but Anna has to book anew.
- More refunds, so refunds have to be reliable. [What is still missing](../roadmap.md#known-gaps).

## Considered and not chosen

- **Waiting for Ben:** Anna could get the seat if Ben does not pay. Her money would hang for up to 15 minutes without an answer.
- **Other seats for Anna:** needs her consent, and so a user interface. Possible later.

## How it is kept

A row in `booking_seats` without `released_at` means that the booking has the seat. A unique index allows one such row for each seat, so PostgreSQL refuses a second owner even if the application is wrong. `SeatOwnershipService` is the only code that gives a booking its seats back or takes them away.
