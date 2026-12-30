# Roadmap

What is not built yet, and what is known to be wrong. The designs behind it were written before the code; check them against the [current pages](README.md) before you build.

## Next features

| | Feature | Design |
|---|---|---|
| 1 | Tickets with a code, and the check at the entry | None yet |
| 2 | Own account: change the name and the email, delete the account | None yet |
| 3 | Block a customer who misuses the platform | None yet |
| 4 | Close showtimes that are over | [Flow F](architecture/003_sequence_flows.md#flow-f-showtime-expiry-the-gatekeeper) |

Also missing: mails that look good ([design](decisions/016_the_look_of_mails_is_made_in_java.md)), roles between customer and admin, passkeys, tracing, a load test, continuous integration.

## Known gaps

**Money and seats**

- Customers can cancel only a whole booking, not single seats of it.
- If a refund fails after it had succeeded and Stripe's message about it never reaches us, nobody notices.
- Chargebacks are not noticed, because we do not listen to Stripe's messages about disputes.

**Shows**

- The public answer about a show does not say that it is cancelled, only that it is not on sale.
- A cancelled show cannot be deleted, and until its end it keeps its theatre, screen and movie from being deleted.
- A movie that is added twice is there twice. Nobody is warned.
- A show is on sale until the minute it begins. The sale cannot be closed earlier.
- Nothing limits how often a program reads the public lists and the seat map.

**Security**

- An admin may do everything in a theatre. There are no smaller roles, for example for the box office.
- Somebody who types Anna's email again and again uses up her codes: she may have to wait an hour for a new one.
- Somebody who knows a password can make its user wait up to 15 minutes with wrong codes of the app.
- `SECOND_FACTOR_KEY` cannot be replaced without everybody setting up the app again.
- Nobody is alerted about entries in the security log, and only the owner can read it.
- An email address that somebody typed at registration stays in `mails` for a day, also if there is no account.
- Nobody can see which Google account is connected to theirs. Only "forgot password" removes it.

**Mails**

- All people share the mails of a day. Somebody with two networks, or with about five accounts, can still use up most of them. Then nobody can register or reset a password until 00:00 UTC, and confirmations wait for the next day.
- When a big show is cancelled, its mails can take more than a day, and [some can be given up](operations.md#a-big-show-is-cancelled).
- We do not learn whether a mail arrived. A mail that comes back is only seen at the mail service.

**Housekeeping**

- Expired idempotency keys, sessions that are over and their refresh tokens are never deleted.
- Old rows in `webhook_events` are never deleted.
