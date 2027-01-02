# Decision 015: Admin work needs an authenticator app

Decided on 2026-12-29. Completes [decision 012](012_sessions_are_checked_in_the_database.md).

## The question

An admin can pay money back, and the owner can make admins. A stolen password must not be enough for that. But the same person also buys tickets, without wanting to look for the phone. Who needs a second proof, when, and how does the server remember it?

## The decision

1. **Admins and the owner must have an app** that shows a new code every 30 seconds (TOTP). Without one, no path below `/admin/` and `/owner/` works.
2. **Asked for the work, not for the login.** One code is enough for the session. For refunds, rights and changes of the own login it may be at most 5 minutes old.
3. **Customers are free to use one.** Then each login asks for it.
4. **The session remembers when a code was shown** (`second_factor_at`). There is no second kind of token.
5. **A login that waits for its code is a session without a role.** It opens nothing but "show the code" and "log out", and ends after 5 minutes.
6. **Connecting an app needs a code by mail**, and replacing one needs a code of the old app as well. Both end all other sessions.
7. **Ten recovery codes** replace a lost phone. If they are lost too, the owner removes the app.
8. **Google replaces the password, never the app.**

## Why

- **The session is read with every request anyway**, so a shown code can count, get old or be taken back at once. Rights in a token would stay valid until it runs out.
- **Closed by default:** without a role a session opens nothing, also no endpoint that is added later. Below `/owner/`, every change needs a new code without anybody thinking of it.
- **The mail before the first app:** otherwise a thief with the password would simply connect his own app.
- **Each code works once.** The step of the last code is stored, so a code that somebody saw cannot be repeated.
- **The secrets are encrypted** with `SECOND_FACTOR_KEY` and tied to the user, so a copy of the database is not enough, and a row does not work for somebody else.

## What it costs

- One more secret that must never get lost, and that cannot be replaced without everybody setting up the app again.
- A code can still be typed into a false website. Passkeys would prevent that; they need a frontend first.
- Whoever knows the password can make the user wait up to 15 minutes with wrong codes.
- If the owner loses phone and recovery codes, only [the database](../operations.md#the-owner-has-lost-the-phone-and-the-recovery-codes) helps.

## Considered and not chosen

- **Spring Security's own factors** (`RequiredFactor`): they know how old a proof is, but not whether the person has an app at all, and that decides between three answers. The same check is also needed in services. We use Spring's roles and add one small check.
- **A second token after the code:** one more thing to store, end and lose, for a fact that is one column.
- **A code at every login of an admin:** annoys at each ticket, and says little eleven hours later.
- **Codes by SMS:** phone numbers can be taken over, and each message costs money.
- **Codes by mail as the second factor:** the mailbox can already reset the password, so it would be the same proof twice.

## How it is kept

All rules stand in `SecurityConfig` and `SecondFactorRules`, the check itself in `SecondFactorCheck`. `EndpointAccessIntegrationTest` goes through every endpoint with a waiting login and without an app, and `RouteTableIntegrationTest` with an old and a fresh code. A new endpoint fails the tests until it stands in their table.
