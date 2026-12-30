# Decision 017: A show copies its seats and prices

Decided on 2026-12-30.

## The question

A theatre changes over time: a row is taken out for repairs, Premium becomes more expensive, Friday gets a price of its own. At the same time, shows of the next weeks are on sale, and people hold tickets for them. What happens to a show when the seat plan or the price list behind it changes?

## The decision

1. **A new show gets copies.** Creating it copies the seats of the screen into `seats`, and the best line of the price list for each seat type into `showtime_prices`.
2. **A later change of the plan or the list never touches a show that exists.** It counts for the shows that are created afterwards.
3. **A show has its own prices**, and an admin can change them, also while it is on sale. New holds get the new price.
4. **A booking keeps what the customer was told**, in `booking_seats`.
5. **Movie and start stay** as soon as somebody has booked, even if that booking has ended.

## Why

- **A ticket is a promise about one seat.** If the plan could change under it, somebody could hold a ticket for a seat that is gone or has become another type.
- **One row for each seat of a show is needed anyway.** It is what a booking locks, see [booking lifecycle](../booking-lifecycle.md#the-idea).
- **The price can be explained later.** Three steps, each with its own table: what the theatre charges, what this show costs, what this customer was told. A refund never has to work out an old price again.
- **Changing the plan is not dangerous.** Admins can prepare it during the day, because no customer waits for these rows and no sale changes.
- **Only a few rows are added:** 500 seats are one `INSERT ... SELECT` in the database.

## What it costs

- **A change does not reach the shows that are planned already.** For a new price, an admin changes each show. For a new seat plan, a show without bookings is deleted and created again; with bookings, seats can only be [blocked](../api.md#from-an-empty-theatre-to-a-show-on-sale).
- If a show moves to another day, it keeps its prices, although the list may say something else for that day. The admin has to look at them.
- The name of a seat type is not copied. A renamed one has the new name in old bookings too.
- `seats` grows with each show.

## Considered and not chosen

- **Reading plan and prices of the theatre directly:** nothing to copy, but each change would reach into running sales and old tickets.
- **Versions of plans and price lists**, with each show pointing to one: saves rows, but every query has to find the right version, and one show could not have a price of its own without a new version for all.
- **Moving a change into the coming shows automatically:** surprises both sides, and has to be refused anyway for each seat that somebody has.

## How it is kept

`ShowtimePlanningService` is the only code that copies. `BookingCreationService` reads prices only from `showtime_prices`, under a shared lock on the show, and whoever changes them takes the exclusive one. So a booking has all old prices or all new ones. `ShowtimePlanningIntegrationTest` changes plan and list after a show was created, and `ShowtimeRaceIntegrationTest` books while an admin changes the show.
