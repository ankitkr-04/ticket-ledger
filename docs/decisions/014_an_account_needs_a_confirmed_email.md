# Decision 014: An account works only after its email is confirmed

Decided on 2026-12-29. Completes [decision 001](001_authentication_strategy.md).

## The question

Eve registers with Anna's email. If the account works at once, Anna cannot use her own address, and Eve's tickets go to Anna. And if the API answers "this email is taken", anybody can find out who has an account. When does an account exist, and who proves what?

## The decision

1. **There is no user before the email is confirmed.** What was typed waits in `registrations` for a day. A code from the mail turns it into an account.
2. **The API never says whether an email has an account.** Registering, "forgot password" and a refused login give the same answer and do the same work. Only the mailbox learns more.
3. **We send codes, not links:** 8 digits, 15 minutes, five tries, once. The code comes back together with an ID that only the page has that asked for it.
4. **A code is made when its mail goes out.** Only a hash with a secret key is stored. A second try to send makes a new code.
5. **"Forgot password" confirms the email too**, because it proves the same thing. It also throws everybody out: all sessions end, and connected logins with Google are removed.
6. **Google counts as proof where it vouches for the address:** `@gmail.com`, or a Google Workspace domain. For any other address we send a code when the login is connected, and later no more.
7. **The ID at Google (`sub`) is the key of such a login**, never the email. If an unconfirmed account has the same email, its password is removed and its sessions end.
8. The first owner from the configuration counts as confirmed.

## Why

- **One rule for all accounts** is easier to keep than "may log in, but not book".
- **Codes work on another device:** read on the phone, typed on the laptop. Some mail programs open links by themselves and would use them up. And we never teach people to click on links in mails about their account.
- **The ID beside the code** keeps two registrations of one email apart. Eve cannot use the code that Anna gets, and Anna's code does not confirm Eve's password.
- **Made at sending:** the 15 minutes begin when the mail leaves, and no readable code is ever in the database. 8 digits could be guessed from a plain hash, therefore the key.
- **Joining with Google is safe:** whoever reads the mailbox could choose a new password anyway. But before the email was confirmed, a stranger could have set the password, so that one goes.

## What it costs

- One step more before the first booking.
- Nobody can register while no mail can be sent. Limits for each email and address, and [a part of the day](../operations.md#configuration) for each kind of mail, keep one person from using them all up.
- "Email or password is wrong, or the email is not confirmed" is less helpful than the exact reason.
- After "forgot password", a login with Google has to be connected again. Otherwise somebody who read the mailbox once and connected their own Google account would stay inside.
- It makes many accounts harder, not impossible: one person can have many addresses.

## Considered and not chosen

- **Log in at once, confirm before booking:** shows who has an account, and saves no step, because customers log in to book.
- **No confirmation:** tickets and warnings go to strangers.
- **A code at each login instead of a password:** one mail for each login, and no login while mails are slow.
- **Asking for the password before joining with Google:** asks for something that the person may have forgotten, and proves no more than the mailbox does.

## How it is kept

`RegistrationService` is the only way to an account with a password, `GoogleLogins` the only one with Google, and `User.mayLogIn` is asked at every use of a session. `OneTimeCodes` makes and checks all codes. The tests compare answers and written rows for known and unknown emails, and search all tables and the log for codes.
