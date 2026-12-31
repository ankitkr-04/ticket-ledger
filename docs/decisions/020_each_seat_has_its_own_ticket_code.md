# Decision 020: Each seat has its own ticket code

Decided on 2026-12-31. Builds on [decision 010](010_refunds_are_stored_and_repeated.md) and [decision 019](019_cancelling_a_show_is_one_short_step.md).

## The question

Anna books three seats. Her friends arrive one after the other, at two doors. What does each of them show, how does the door know that it is real and was not used before, and what happens to it when Anna gets her money back?

## The decision

1. **Each seat has a code of its own.** It is made when the booking is confirmed, and never changes.
2. **The code is only a random name.** It has 26 letters and digits, more than 128 random bits, and says nothing about the seat or the customer. It has no signature.
3. **The door asks the database.** Whether the ticket is valid follows from the booking and the show at this moment.
4. **Each code lets one person in, once.** A second try is refused and says when the first one was.
5. Only the customer can read the codes, with a request of its own. They are in no mail, no log and no answer to an admin.

## Why

- **People do not arrive together.** With one code each, nobody has to wait outside for Anna.
- **A ticket can stop being valid.** The customer cancels, an admin refunds, the show is cancelled. The database knows that at once; a ticket that proves itself does not.
- **A refund that is refused needs no new ticket.** The booking is valid again, and so is the same code.
- **Two doors need one place that decides.** An entry locks the booking, like a refund does. So one ticket cannot open two doors, and nobody comes in and gets the money back at the same moment.
- **No new secret.** A key for signatures would have to be kept safe and replaced one day, with tickets already sold.

## What it costs

- **The door needs a connection to the server.** Without one, nobody can be checked.
- The codes are stored as they are, because the customer reads them again and again. Whoever can read the table can come in.
- Whoever has a copy of a code can come in with it. The first one gets in, the second one does not.
- A group has several codes to show or to pass on.

## Considered and not chosen

- **One ticket for each booking:** one code to show, but the group has to come together, or the door has to count.
- **Signed tickets that work offline:** the door could check them without a connection. But it would not know of a refund, a cancelled show, or an entry at the other door, and these are the cases that matter. A theatre whose connection often fails would be a reason to look at this again.

## How it is kept

`TicketCodes` makes the codes, `BookingQueryService.findTickets` is the only place that gives them away, and `CheckInService` lets people in. A unique index allows each code once, and a check constraint keeps the time of an entry and the admin at the door together. `CheckInIntegrationTest` shows one ticket at several doors at once, lets an entry race against a cancel and a refund, and searches logs, mails and all other tables for the code.
