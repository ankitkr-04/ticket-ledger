# Decision 018: The seat map is public, and it is two answers

Decided on 2026-12-30.

## The question

Before somebody books, they want to see the room: where the seats are, what they cost, which are taken. Many people look at the same show, and the picture has to stay fresh while they choose. Who may see it, what does it say about a taken seat, and how does it reach an app without sending the whole room every few seconds?

## The decision

1. **Everybody may read it**, without a login.
2. **Two answers.** `/showtimes/{id}/seats` has the room: rows, places, types, prices. `/showtimes/{id}/seats/taken` has only the names of the seats that are taken.
3. **An app reads the first one once, and the second one again and again.** The answer says when to ask next (`pollAfterMs`, 4 seconds today).
4. **Held and sold look different, and the same for everybody.** Blocked seats look like sold ones.
5. **A seat has a name, such as `F12`, and no ID.** Bookings use the name too.
6. Both answers have a weak `ETag` made from their content, `Cache-Control: no-cache`, and are compressed.

## Why

- **People choose first and log in later.** A login before the map only drives them away, and the box office shows the same picture to everybody.
- **The room hardly ever changes, the taken seats change all the time.** We measured a made-up room with 500 seats, 40 % of them taken:

  | Answer | Size | Compressed |
  |---|---|---|
  | One object for each seat, with an ID | 91.0 kB | 9.1 kB |
  | Rows and taken seats in one answer | 18.2 kB | 2.3 kB |
  | The room alone, read once | 17.1 kB | 1.7 kB |
  | The taken seats alone, read every few seconds | 1.1 kB | 0.5 kB |

- **Held is not sold.** A held seat can be free again in a few minutes. Somebody who wants just this seat can wait for it. Visitors without an account are future customers, and hiding this from them protects nothing.
- **The same for everybody** needs no user, so the answer stays one query and can stay public. An app knows its own seats from its own booking.
- **Blocked looks like sold**, because customers can do the same with both, namely nothing. What a theatre keeps for itself is its own business.
- **A name can be read, said and checked** by people, and fits on a ticket. It is unique within a show.

## What it costs

- An app has to put two answers together, and to mark the customer's own seats itself.
- The picture can be some seconds old. Only the booking decides, and it names the seats that are gone.
- Everybody can watch how well a show sells. The same is true at the box office.
- Each look is a query. Nothing limits programs that ask too often [yet](../roadmap.md#known-gaps).
- The `ETag` saves sending, not reading: the server has to build the answer to compare it.

## Considered and not chosen

- **One answer with everything:** simpler, but it sends the room again with each question.
- **Marking the customer's own seats in the answer:** then it needs a login, and no two people get the same answer.
- **Only "taken", without held:** hides that waiting can be worth it.
- **WebSockets or server-sent events:** changes would arrive at once, but each viewer needs an open connection. Asking every few seconds is enough, because the booking decides anyway. Hundreds of viewers of one show, or changes that must arrive within a second, would be a reason to look at this again.
- **An `ETag` from the time of the last change:** that time is set before the commit, so it can be older than what somebody has read already.

## How it is kept

`PublicShowtimeService` builds both answers, and `ShowtimeController` adds the headers. The public paths are written out one by one in `SecurityConfig`, for `GET` and `HEAD` only, so a new path below them is not open by accident. `PublicSeatsIntegrationTest` checks that blocked looks like sold, that the taken seats need one query, and that an answer is sent again only after a change.
