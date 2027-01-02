# Decision 012: Sessions are in the database, and each request checks them

Decided on 2026-12-29. Replaces three parts of [decision 001](001_authentication_strategy.md): access tokens that are checked without the database, "logout ends every device", and "a used token ends all sessions". Two kinds of tokens, and refresh tokens that work once, still hold.

## The question

Ben logs out everywhere and logs in again on his laptop. Then his old phone wakes up and sends its old token. We could not tell this from a theft, so the laptop was logged out too. Logout also left access tokens valid for up to 15 minutes, and somebody with a stolen token could refresh it for ever. What is a login, and when does it end?

## The decision

1. **A login is a row in `sessions`**, one for each device. The access token names the user ID and the session ID, never the email.
2. **Each request loads the session and the user, in one query.** If the session has ended, or the user is disabled or deleted, the answer is 401.
3. **A session has a fixed end** that no refresh moves: 30 days for customers, or 7 days without use. 12 hours for `ADMIN` and `OWNER`. The role of today counts, so a customer who becomes an admin does not keep the long session.
4. **Only a used token of an open session counts as stolen.** It ends this session. For an admin or owner it ends all their sessions.
5. **Logout ends this device**, or all of them with `{"allDevices": true}`.
6. **One order of locks for everything about accounts:** the code from a mail, the user, the invitation, rows of access, sessions sorted by ID. Only then somebody looks at the token. After each lock, everything that decides is checked again.

## Why

- **We asked the database anyway.** Each request already loaded the user, so that a lost role works at once. The session comes with the same query, found by its primary key.
- **Logout has to mean logout.** On a shared computer, 15 minutes are long.
- **Used and logged out are two facts.** With one flag for both, any old token could end a new login, as often as it was sent.
- **An ID never changes hands.** The email of a deleted account is free again, and an old token must not open the new account.
- **Admins get shorter and stricter rules**, because they can pay money back.

## What it costs

- No request with a token works without the database. For this application that changes nothing, because every answer needs it.
- If the answer to a refresh gets lost, the client repeats the old token and is logged out. There is no grace time, because a thief would have it too.
- Everybody had to log in once again when this came, because old tokens belong to no session.
- One row for each login. Old ones are deleted [30 days after their end](../operations.md#configuration).

## Considered and not chosen

- **Shorter access tokens without a check:** more refreshes, and logout would still be late.
- **A list of ended tokens in a cache:** a second store that can be wrong or empty. PostgreSQL is the only source of truth.
- **A version number on the user:** ends all devices or none.
- **Only a session cookie, no access token:** right for a website, but apps and other services call this API too.

## How it is kept

`SessionService` is the only code that opens, continues and ends sessions. `JwtUserConverter` checks them. A constraint makes sure that an ended session has a reason. `SessionIntegrationTest` tests each rule, also with a refresh and a logout at the same time.
