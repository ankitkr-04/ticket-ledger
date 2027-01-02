# Roadmap

What is not built yet, and what is known to be wrong. The designs behind it were written before the code; check them against the [current pages](README.md) before you build.

## Next features

The API is complete for its first version: from an empty theatre to a customer at the door, with refunds, cancelled shows and the customer's own account. Still missing around it:

- Mails that look good ([design](decisions/016_the_look_of_mails_is_made_in_java.md))
- A frontend
- Roles between customer and admin, and passkeys
- Tracing across servers, a load test

## Known gaps

**Money and seats**

- Customers can cancel only a whole booking, not single seats of it.
- Disputes at the bank are only watched. The evidence has to be sent in Stripe's dashboard, and the ticket stays valid, also if the money is lost.
- When a show is cancelled, the mail promises the money back also to a customer who disputes the payment.
- If a refund was paid in several parts, we notice only for the biggest one that it failed later, unless Stripe tells us.

**Tickets**

- An entry cannot be taken back, and no answer shows who has come in.
- Nobody can be checked while the door has no connection to the server.

**Shows**

- A cancelled show cannot be deleted, and until its end it keeps its theatre, screen and movie from being deleted.
- A movie that is added twice is there twice. Nobody is warned.
- A show is on sale until the minute it begins. The sale cannot be closed earlier.
- Nothing limits how often a program reads the public lists and the seat map.

**Security**

- An admin may do everything in a theatre. There are no smaller roles, for example for the box office or the door.
- Somebody who types Anna's email again and again uses up her codes: she may have to wait an hour for a new one.
- Somebody who knows a password can make its user wait up to 15 minutes with wrong codes of the app.
- `SECOND_FACTOR_KEY` cannot be replaced without everybody setting up the app again.
- Work that waits for a lock does not look at the login again. Somebody who is logged out in these seconds still finishes it.
- Phone numbers in the names and addresses of theatres, and whole sentences in the titles of movies, still reach our mails. Only links are broken.
- Nobody is alerted about entries in the security log, and only the owner can read it.
- An email address that somebody typed at registration stays in `mails` for a day, also if there is no account.
- People see that a login with Google is connected to their account, and since when, but not which Google account it is.
- Only the database can give an account back whose email a stranger has changed ([how](operations.md#somebody-has-taken-over-an-account)).
- A customer who is blocked gets no mail about it.

**Mails**

- All people share the mails of a day. Somebody with two networks, or with about five accounts, can still use up most of them. Then nobody can register or reset a password until 00:00 UTC, and confirmations wait for the next day.
- When a big show is cancelled, its mails can take [several days](operations.md#a-big-show-is-cancelled).
- We do not learn whether a mail arrived. A mail that comes back is only seen at the mail service.

**Housekeeping**

- A deleted account keeps its name and email in the table `users`. Nothing removes them later.
