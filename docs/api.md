# API guide

For developers who call TicketLedger from an app, a website or another service.

Base path: `/api/v1`. Bodies are JSON. Times are UTC in ISO 8601, IDs are UUIDs.

This page explains how to work with the API. For every field, open Swagger on a server with the `dev` profile: `/swagger-ui/index.html`, or `/v3/api-docs` for the OpenAPI file.

## Endpoints

**Accounts and logins**, all below `/auth`

| Method and path | Who | Success |
|---|---|---|
| `POST /register` | Anyone | 202, `registrationId`; a code goes out by mail |
| `POST /register/confirm` | Anyone with that code | 201, tokens |
| `POST /register/resend` | Anyone | 202, a new code goes out |
| `POST /login` | Anyone | 200, tokens |
| `POST /google/nonce` | Anyone | 200, `nonce` for Google's button |
| `POST /google` | Anyone with a token of Google | 200, tokens, or 202, `loginId` |
| `POST /google/confirm` | Anyone with the code from the mail | 200, tokens |
| `POST /refresh` | Anyone with a refresh token | 200, new tokens |
| `POST /logout` | Signed in | 204, this device or all of them are logged out |
| `POST /password/forgot` | Anyone | 202, `resetId`; a code goes out by mail |
| `POST /password/reset` | Anyone with that code | 204, all devices are logged out |
| `POST /password` | Signed in | 204, all other devices are logged out |
| `GET /sessions` | Signed in | 200, the devices that are logged in |
| `DELETE /sessions/{id}` | Signed in | 204, that device is logged out |
| `GET`, `PUT /notifications` | Signed in | 200, whether a new login causes a mail |
| `POST /second-factor` | Signed in, has an app | 204, the code was right |
| `GET`, `PUT /authenticator` | Signed in | 200, whether there is an app, and whether a login asks for it |
| `POST /authenticator/code`, `/authenticator`, `/authenticator/confirm` | Signed in | 202, 200, 200: the [three steps to an app](#authenticator-app) |
| `POST /recovery-codes` | Signed in, has an app | 200, ten new codes |
| `DELETE /authenticator` | Customer | 204, the app is removed |

**Looking around**, open to everybody, `GET` only

| Path | Answer |
|---|---|
| `/cities` | Cities where a coming show is on sale, by name |
| `/theaters?city=`, `/theaters/{id}` | Theatres, also without a coming show |
| `/movies?city=&title=`, `/movies/{id}` | Movies with a coming show on sale; by ID also others |
| `/showtimes?movieId=&theaterId=&city=&from=&to=` | Coming shows on sale, by start time, with the number of free seats. Name at least a movie, a theatre or a city. |
| `/showtimes/{id}` | One show with its prices, also if it is paused, cancelled or has begun |
| `/showtimes/{id}/seats` | The [seat map](#the-seat-map): places and prices |
| `/showtimes/{id}/seats/taken` | Which seats are held or sold now |

**Your own account**, for whoever is signed in. [How it works](#your-own-account)

| Method and path | Success |
|---|---|
| `GET`, `PATCH /me` | 200, your account and role, how you can log in, and the theatres where you may act as an admin |
| `DELETE /me` | 204, the account is deleted |
| `POST /me/email`, `/me/email/confirm` | 202, a code goes to the new email; 204, it counts now |
| `GET /me/external-logins`, `DELETE /me/external-logins/{id}` | 200, the accounts at Google that open this one; 204, one is removed |
| `POST /me/proof-code` | 202, a code goes out, for an account with neither a password nor an app |

**Bookings**, for whoever is signed in

| Method and path | Success |
|---|---|
| `POST /bookings` | 201, seats are held |
| `GET /bookings`, `GET /bookings/{id}` | 200, your own bookings, the newest first |
| `POST /bookings/{id}/payment` | 200, what the frontend needs to pay |
| `POST /bookings/{id}/cancel` | 200, the cancelled booking |
| `GET /bookings/{id}/tickets` | 200, one [ticket](#tickets) for each seat |
| `POST /invitations/accept` | 204, the account is an admin now. Not for the owner. |

**Work in a theatre**, all below `/admin`, for its admins

| Method and path | Success |
|---|---|
| `GET /theaters`, `GET`, `PATCH /theaters/{id}` | 200, your theatres, and their rules: break, seats per customer, time to cancel |
| `GET`, `POST /theaters/{id}/seat-types`, `PATCH`, `DELETE .../{seatTypeId}` | 200, 201, 200, 204 |
| `GET`, `PUT /theaters/{id}/prices` | 200, the price list |
| `POST /theaters/{id}/check-ins` | 200, [somebody may come in](#at-the-door) |
| `GET /theaters/{id}/showtimes` | 200, its shows, drafts too, with the numbers of seats |
| `GET`, `POST /theaters/{id}/screens`, `PATCH`, `DELETE /screens/{id}` | 200, 201, 200, 204 |
| `GET`, `PUT /screens/{id}/seat-plan` | 200, the seat plan |
| `POST /screens/{id}/showtimes` | 201, one draft for each start time |
| `GET`, `PATCH`, `DELETE /showtimes/{id}` | 200, 200, 204 |
| `PATCH /showtimes/{id}/status` | 200, the sale has begun, goes on or is paused |
| `POST /showtimes/{id}/cancel` | 200, the cancelled show, and how many bookings a job ends now |
| `GET /showtimes/{id}/bookings?status=` | 200, the bookings of a show |
| `PUT /showtimes/{id}/prices`, `/showtimes/{id}/blocked-seats` | 200, the show |
| `GET`, `POST /movies` | 200, 201; all theatres share one list |
| `GET /bookings/{id}` | 200, one booking with its customer, each try to pay and all refunds |
| `POST /bookings/{id}/refund` | 200 or 202, the refund |
| `GET /theaters/{id}/refunds?open=` | 200, its refunds, those that are not finished first |
| `GET /theaters/{id}/audit-log?action=` | 200, what admins and the system did there |

**Theatres and movies**, below `/owner` and only for the role `OWNER`

| Method and path | Success |
|---|---|
| `GET`, `POST /theaters`, `PATCH`, `DELETE /theaters/{id}` | 200, 201, 200, 204 |
| `PATCH`, `DELETE /movies/{id}` | 200, 204 |

**Money and log of all theatres**, below `/owner` and only for the role `OWNER`

| Method and path | Success |
|---|---|
| `GET /refunds?needsPerson=` | 200, the refunds of all theatres, with their IDs at the payment provider |
| `GET /disputes?open=` | 200, the payments that customers dispute at their bank, see [operations](operations.md#a-customer-disputes-a-payment-at-the-bank) |
| `POST /refunds/{id}/settle` | 200, the refund is [settled by hand](#settling-a-refund-by-hand) |
| `GET /audit-log?action=` | 200, what admins, the owner and the system did |

**Rights**, all below `/owner` and only for the role `OWNER`

| Method and path | Success |
|---|---|
| `POST /invitations` | 201, the invitation, with its code if it does not go out by mail |
| `GET /invitations?open=`, `DELETE /invitations/{id}` | 200, 204. `open=true`: only those that somebody can still accept |
| `GET /admins`, `DELETE /admins/{userId}` | 200, 200; a removed admin is a customer again, and the answer lists the invitations that are still open |
| `PUT`, `DELETE /theaters/{theaterId}/admins/{userId}` | 204, access to one theatre is given or taken away |
| `DELETE /users/{userId}/authenticator` | 204, for somebody who has lost the phone and the recovery codes |
| `GET /users?email=` | 200, the account with exactly this email, or an empty list |
| `POST /users/{userId}/disable`, `/enable` | 200, a [customer is blocked](#blocking-a-customer), or may log in again |
| `GET /security-events` | 200, who changed rights, and what looks like an attack |

Stripe calls [`POST /webhooks/stripe`](#stripe-webhook).

## Answers and errors

A successful answer is the thing itself, without a wrapper ([why](decisions/009_shape_of_answers_and_errors.md)). Fields without a value are left out. Money always names its currency, and the amount is text, so that no digit is lost:

```json
{ "amount": "250.00", "currency": "INR" }
```

Every error has the same body. It follows the standard [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457.html), with the content type `application/problem+json`:

```json
{
  "title": "Conflict",
  "status": 409,
  "detail": "Selected seats are already booked",
  "code": "SEAT_ALREADY_BOOKED",
  "requestId": "48ac6b1e-f5f0-41c3-b71b-2fed500c8d53",
  "context": { "seats": ["F12"] }
}
```

- Decide by `code`. Codes stay the same; the text in `detail` may change.
- `context` is only there when it helps.
- `INVALID_REQUEST` has `errors` instead, one entry for each problem: `{"field": "email", "message": "..."}`.
- Every answer names its request in the header `X-Request-ID`. Show it to users who need support, because it is in our log.
- **Every path can answer `503 SERVER_BUSY`**, when all connections to our database are in use. Wait as long as the header `Retry-After` says, a few seconds, and repeat, with the same `Idempotency-Key` if there is one.
- A website can read the headers `ETag`, `Location`, `Retry-After` and `X-Request-ID`. A browser hides all others of ours.

**Lists** look like `{"items": [...], "nextCursor": "..."}`, at most 100 items, the newest first. Cities are sorted by name, shows by their start, and the refunds of a theatre begin with those that are not finished. To get the next page, send `nextCursor` as the parameter `cursor`. On the last page it is left out.

**Times** are answered in UTC. A theatre has a `timeZone`: show the start of a show in it, not in the one of the phone. In a request, a time needs seconds and an offset, such as `2027-01-10T18:30:00+05:30`.

A body may have 64 KB at most, below `/admin/` 256 KB, otherwise the answer is `413 REQUEST_TOO_LARGE`. It must arrive within about 20 seconds, otherwise the answer is `408 REQUEST_TOO_SLOW`. Both are checked before the login. A body in chunks may have no chunk extensions and no trailers, otherwise the answer is `400 MALFORMED_REQUEST`.

## Creating an account

An account exists only after its email is confirmed ([why](decisions/014_an_account_needs_a_confirmed_email.md)).

1. `POST /auth/register` with `email`, `password`, and optionally `fullName` and `profileImageUrl` (begins with `https://`, at most 2000 characters). The answer is a `registrationId`. **It is the same if the email has an account already**; then the mail says so and contains no code.
2. The user types the code from the mail. Send it as `{"registrationId": "...", "code": "12345678"}` to `/auth/register/confirm`. The answer contains tokens, so the user is logged in.

A code has 8 digits and works once, for 15 minutes and five tries. `/auth/register/resend` sends a new one, and the old one stops working. A registration waits for 24 hours.

A new password needs 15 to 128 characters of any kind. One that is on the [public list of leaked passwords](https://haveibeenpwned.com/Passwords) is refused with `PASSWORD_LEAKED`. Everybody who registers is a customer. An email is the same in upper and lower case, and spaces around it are ignored.

**Forgot password:** `/auth/password/forgot` takes `{"email": "..."}` and returns a `resetId`, also for an email without an account. `/auth/password/reset` takes `resetId`, `code` and `newPassword`. It ends all sessions, removes connected logins with Google, and confirms the email, but does not log in. A password that is refused does not use up the code.

## Signing in

`POST /auth/login` returns two tokens:

```json
{
  "accessToken": "eyJ...", "refreshToken": "q3Jf...", "tokenType": "Bearer", "expiresIn": 900,
  "secondFactorRequired": false, "passwordLeaked": false
}
```

If `passwordLeaked` is true, ask the user to choose another password. The login works all the same. If `secondFactorRequired` is true, [a code is missing](#authenticator-app).

`401 LOGIN_FAILED` has one text for a wrong email, a wrong password, an email that is not confirmed and a disabled account, so that nobody can find out who has an account. Show the user "forgot password", which also confirms the email.

| | Access token | Refresh token |
|---|---|---|
| Use | `Authorization: Bearer <token>` on each request | Only for `POST /auth/refresh` |
| Lifetime | 15 minutes | 7 days for customers, 12 hours for the roles `ADMIN` and `OWNER` |
| Ends at once by logout | Yes | Yes |

`expiresIn` is in seconds.

**A login is a session**, one for each device. Every request checks that it is still open. It ends for good 30 days after the login of a customer, and 12 hours after that of an admin or owner, however often you refresh. No token lives longer than its session. After that, or if an account is disabled or deleted, the answer is 401 and the user has to log in again.

**Each refresh token works once.** `/auth/refresh` takes `{"refreshToken": "..."}` and returns a new pair; store both. If a used token comes back while its session is open, we assume that it was stolen and end the session. For an admin or owner, all sessions end. So never refresh from two places at the same time: let one request refresh while the others wait.

**Logging out:** `POST /auth/logout` without a body ends the session of the access token. With `{"allDevices": true}` it ends all sessions of the user. `GET /auth/sessions` lists them, and `DELETE /auth/sessions/{id}` ends one.

**Changing the password:** `POST /auth/password` with `currentPassword` and `newPassword`. All other sessions end. An account that was made with Google has no password and gets `WRONG_PASSWORD` here; "forgot password" sets the first one.

**Mails about logins:** customers get one when a device is new for the account, admins and the owner at every login. `PUT /auth/notifications` with `{"newLogin": false}` switches them off. An admin gets `409 WARNING_NOT_CONFIRMED` first: show `context.warning`, and send the request again with `"understood": true`. The owner cannot switch them off.

### Google

This works only if the server has a client ID of Google. Otherwise all three paths answer `404 GOOGLE_LOGIN_NOT_AVAILABLE`.

1. Get a `nonce` from `/auth/google/nonce` and give it to [Google's button](https://developers.google.com/identity/gsi/web/guides/overview) as `data-nonce`. It works once, for 10 minutes.
2. Send what the button returns as `credential` to `/auth/google`: `{"idToken": "..."}`.
3. `200` contains tokens like a login. `202` contains a `loginId`: send it with the code from the mail to `/auth/google/confirm`.

| First login with Google | What happens |
|---|---|
| The email ends in `@gmail.com`, or belongs to a Google Workspace domain | Logged in at once, because Google vouches for the address |
| Any other email | One code by mail, and never again for this Google account |
| The email has an account here | Both are joined, and either way of signing in works |
| ... which nobody had confirmed | Joined too, but its password is removed and its sessions end, because a stranger may have set it |

Later logins go by the ID at Google, so the email there may change.

### Authenticator app

Admins and the owner need an app that shows a new code every 30 seconds, such as Google Authenticator. Without one, every path below `/admin/` and `/owner/` answers `403 SECOND_FACTOR_SETUP_REQUIRED`. Customers may use one.

**Connect an app** in three steps, while signed in:

1. `POST /auth/authenticator/code` sends a code by mail.
2. `POST /auth/authenticator` with `{"emailCode": "..."}` returns `secret` and `uri`. Show the `uri` as a QR code.
3. `POST /auth/authenticator/confirm` with `{"code": "..."}` from the app, within 15 minutes. The answer has ten recovery codes. Each replaces the app once, and **they are shown only here**.

The same steps replace an app. The old one works until step 3. Then all other devices are logged out.

**Show a code:** `POST /auth/second-factor` with `{"code": "..."}`, from the app or a recovery code. It counts for this session.

| Request | Needs a code |
|---|---|
| Below `/admin/` and `/owner/` | Once in the session |
| A refund, cancelling a show, and every change below `/owner/` | From the last 5 minutes |
| Changing the email, removing a login with Google, deleting the account | From the last 5 minutes, if the account has an app. The answer is then [`PROOF_REQUIRED`](#proving-that-it-is-you) |
| Changing the password, replacing or removing the app, new recovery codes, accepting an invitation, switching mails or the question at the login off | From the last 5 minutes, if the account has an app |
| Everything else | No |

If it is missing or too old, the answer is `403 SECOND_FACTOR_REQUIRED`, except where the table says something else. Ask for a code, send it, and repeat the request.

**At the login:** customers with an app are asked at each login, admins only if they want (`PUT /auth/authenticator` with `{"askAtLogin": true}`). Then the login answers `secondFactorRequired: true`, and its tokens open nothing yet. Send the code to `/auth/second-factor` with the access token within 5 minutes, then refresh to get new tokens.

### Too many attempts

`429 TOO_MANY_ATTEMPTS` says in the header `Retry-After` how many seconds to wait. During a pause, a right password is refused too.

| Counted | Limit |
|---|---|
| Wrong passwords for one account from one address | 5, then pauses that grow from 1 to 15 minutes |
| Wrong passwords for one account from everywhere | 50 in an hour, then 15 minutes |
| Wrong passwords, wrong codes from mails and refused tokens of Google, from one address | 100 in 15 minutes, then 15 minutes |
| Wrong codes of an app, and wrong recovery codes, of one user | 5, then pauses that grow from 1 to 15 minutes |
| Asking for a code by mail | In an hour 3 for one email from one address, 6 for one email, 20 from one address. In 24 hours 40 from one network (one IPv4 address, or a /48 of IPv6), and 5 while only the mails that are kept for codes are left of the day |
| Asking for a `nonce` for Google, from one address | 100 in 15 minutes |

`503 NO_MORE_MAILS_TODAY` means that no more codes of this kind go out before 00:00 UTC. New people reach this limit earlier than a forgotten password does. `503 SERVER_BUSY` means that too many passwords are checked at once, or that no connection to our database was free; repeat after a moment. A password or code that we could not check does not count as a try.

## Your own account

`GET /me` has the email, the name, the picture and the role. `hasPassword` and `externalLogins` say how this person can log in.

`PATCH /me` changes `fullName` and `profileImageUrl`. A missing field stays as it is, and `null` removes it. The picture is an address that begins with `https://`; we never open it.

### Proving that it is you

A session can be stolen or left open. So changing the email, removing a login with Google and deleting the account need a proof. Each account has one kind, the first in this table that fits:

| `context.proof` | The account has | What to send |
|---|---|---|
| `APP_CODE` | An authenticator app | Its code to `/auth/second-factor`, at most 5 minutes before. The password is not enough. |
| `PASSWORD` | A password | `password` in the body of the change |
| `EMAIL_CODE` | Neither, only a login with Google | `emailCode` in the body of the change. `POST /me/proof-code` sends it by mail. |

If the proof is missing, the answer is `403 PROOF_REQUIRED`, and `context.proof` names the kind. So send the request, ask for what is missing, and send it again. **`DELETE` takes the proof in its body too**, for example `{"password": "..."}`; make sure that your HTTP library sends it. A wrong password [counts](#too-many-attempts) like a failed login.

### Changing the email

1. `POST /me/email` with `newEmail` and the proof. A code goes to the new address. **The answer is the same if somebody has this email already**; then the mail there says so and contains no code.
2. `POST /me/email/confirm` with `{"code": "..."}` from the newest mail, within 15 minutes.

Until step 2 nothing changes. Then the new email logs in, all other sessions end, codes that went to the old email stop working, and the old address gets a mail. Logins with Google stay. If somebody took the address in the meantime, the answer is `409 EMAIL_ALREADY_EXISTS`.

### Logins with Google

`GET /me/external-logins` has an `id`, the `provider` and `addedAt` for each. We do not know their name or email at Google.

Removing one ends all other sessions of the account; the one that asked stays. Whoever signs in with Google again and has the email of the account connects it again. The last way to log in cannot be removed: `409 LAST_WAY_TO_LOG_IN`. "Forgot password" sets a password first, but it also removes all logins with Google.

### Deleting the account

`DELETE /me` with the proof ends all sessions and removes every way to log in, at once and for good. The email is free for a new account, which does not get the old bookings. Bookings and payments stay, but theatres do not see the name and the email any more.

`409 ACCOUNT_STILL_NEEDED` lists the reasons in `context.neededFor`:

| Reason | What it means for your user |
|---|---|
| `HOLD` | There is an unpaid booking. [Cancel](#cancelling) it, or wait until it is over. |
| `COMING_TICKET` | A ticket for a show that is not over. Cancel it if that is still possible, or wait. |
| `REFUND` | Money is still on its way back. |
| `ROLE` | Admins and the owner cannot delete their account. The owner has to remove the admin first. |

## Finding a show

`/cities`, `/movies`, `/showtimes`, `/showtimes/{id}`: each answer has the names or IDs for the next call. Nobody needs a token. Upper and lower case do not matter in `city` and `title`.

Lists contain only shows that a customer can book. A draft or a deleted show answers 404, like one that does not exist. A show that is paused or cancelled, or has begun, can still be read by its ID, so that old links work; `onSale` is false then, and `cancelled` says whether it was cancelled.

A single show also has its prices, `maxSeatsPerCustomer`, and `cancelBefore`: until how many seconds before the start its theatre lets customers [cancel a ticket](#cancelling).

### The seat map

It comes in two answers, because the room hardly ever changes and the taken seats change all the time ([why](decisions/018_the_seat_map_is_public_and_is_two_answers.md)).

1. Read `/showtimes/{id}/seats` **once**, and draw it. `y` counts the rows from the canvas, `x` the places from the left, and a missing `x` is an aisle. `type` is the position in `seatTypes`, which has the prices. A seat is called by row and number: `F12`.
2. Read `/showtimes/{id}/seats/taken`, and again after `pollAfterMs` while somebody looks at the map. Take the number from each answer, because it is a setting of the server.

```json
{ "held": ["F2", "F12"], "sold": ["A1"], "pollAfterMs": 4000 }
```

- Everybody sees the same, also without a login. `held` can become free again. `sold` cannot be chosen, and also contains seats that the theatre keeps for itself.
- **The customer's own seats are in `held` too.** Which ones are theirs is in their booking: after `POST /bookings`, mark its `seats` as chosen.
- Both answers have an `ETag`. Send it back as `If-None-Match`, and the answer is `304` without a body as long as nothing has changed. A browser does that by itself, so a website need not handle the header.
- A seat that is not named can still be gone in the next second. Only `POST /bookings` decides.

## Holding seats

```http
POST /api/v1/bookings
Authorization: Bearer eyJ...
Idempotency-Key: 6f1c1c1e-5c0a-4a36-9f0e-0b8d1f8f3a10

{
  "showtimeId": "<uuid>",
  "seats": ["F11", "F12"],
  "expected": {
    "total": { "amount": "500.00", "currency": "INR" },
    "startTime": "2027-01-10T13:00:00Z"
  }
}
```

You get all seats or none. `expected` is what the customer saw: the sum of the seats, and the start of the show. If one of them is not true any more, nothing is held and the answer names the new value. So nobody pays another price than the one on the screen.

The answer contains the booking with status `HELD`, the show, the seats with their prices, the total, and `expiresAt`. The hold lasts 10 minutes, or 5 to 15 if the theatre has decided so for this show, and is not extended. So count down to `expiresAt`. Now [open the payment](#paying).

**Limits:** a customer has only one unpaid booking in a show, and at most `maxSeatsPerCustomer` seats there, held and paid ones together. That is 10, unless the theatre has decided something else, 20 at most.

### Retry safely with the idempotency key

Networks fail after the server has done the work. The key makes a repeat harmless:

1. Create one UUID for each booking the user wants to make.
2. Send the same key **and the same body** each time you retry.
3. If the first request succeeded, you get its answer again and no second booking. The answer is the one from back then, so the status is `HELD` even if the booking was confirmed since.

The same key with a different body gives `422 IDEMPOTENCY_CONFLICT`. After a request that failed, the key is still free and may be used again. We keep the stored answer for 24 hours; the same key after that counts as a new request.

### What to do with an error

| Answer | What it means for your user |
|---|---|
| `409 SEAT_ALREADY_BOOKED` | Someone was faster. `context.seats` names all that are gone. Let the user choose others. |
| `409 PRICE_CHANGED`, `SHOW_CHANGED` | `context.total` or `context.startTime` has the new value. Show it, and ask the user again. |
| `409 UNPAID_BOOKING_EXISTS` | They hold seats in this show, perhaps on another device. `context.bookingId` names the booking: offer to pay or to [cancel](#cancelling) it. |
| `409 TOO_MANY_SEATS` | `context` has the `maximum`, and how many are `alreadyYours`. |
| `503 CONCURRENCY_FAILURE` | Too many people want these seats right now. Wait a moment and repeat with the **same** key. |
| `409 SHOWTIME_CLOSED`, `SHOWTIME_STARTED` | The show is not on sale. Do not retry. |
| `404 SHOWTIME_NOT_FOUND` | The show is not there any more. |
| `400 SEATS_NOT_FOUND` | This show has no such seat; `context.seats` names it. Load the seat map again. |

For a changed request, always use a **new** key.

## Paying

`POST /bookings/{id}/payment`, without a body and without an `Idempotency-Key`:

```json
{
  "paymentId": "<uuid>",
  "provider": "STRIPE",
  "clientSecret": "pi_..._secret_...",
  "amount": { "amount": "250.00", "currency": "INR" },
  "expiresAt": "2026-12-28T14:30:00Z"
}
```

1. Give `clientSecret` to Stripe's library in the browser. Do not store or log it.
2. If a card is declined, let the customer try again with the same secret. If you lost it, call again: you get the same payment.
3. When Stripe's library says that it is done, read `GET /bookings/{id}` until the status is not `HELD` any more. **Only this answer says whether there is a ticket.** What the browser gets from Stripe does not.

`HELD` with an `expiresAt` in the past means that we are still finding out whether the payment worked. That takes a few minutes at most. Show "confirming", not "expired".

| Answer | What it means for your user |
|---|---|
| `409 BOOKING_NOT_PAYABLE` | The hold is over, or the booking is paid already. Read the booking. |
| `503 PAYMENT_PROVIDER_UNAVAILABLE` | Stripe does not answer. The seats stay held, so repeat after a moment. |
| `404 BOOKING_NOT_FOUND` | There is no such booking, or it belongs to somebody else. |

## Cancelling

`POST /bookings/{id}/cancel`, without a body and without a key. Repeating it is safe. There are two cases:

- **A hold (`HELD`, also after `expiresAt`).** The payment is closed at Stripe first, so nobody can pay it any more, and then the seats are free. If money arrives all the same, it goes back by itself. Offer this when the user leaves the payment or wants other seats: closing the page does not free them before the hold ends.
- **A ticket (`CONFIRMED`), until `cancellableUntil`, and only while nobody has come in with this booking.** The customer gets the full amount back, for all seats of the booking. The answer does not wait for Stripe, and the seats are free only when the money is paid back.

`cancellableUntil` is in the booking. Offer to cancel a ticket only if the field is there. In a hold it says until when the customer could cancel after paying, so show it before they pay. It is left out when the time is over, when somebody has come in, when the show is cancelled, and for all other states.

| Answer | What it means for your user |
|---|---|
| `200`, `CANCELLED` | It was a hold, and the seats are free. |
| `200`, `REFUND_INITIATED` | It was a ticket. `refund.status` is `RUNNING`: the money is on its way. |
| `200`, `REFUND_REQUIRED` | The theatre has cancelled the show, and the money is on its way. |
| `409 TOO_LATE_TO_CANCEL` | The ticket stays valid. `context.cancellableUntil` is the time that counted. |
| `409 ALREADY_CHECKED_IN` | Somebody has come in with a ticket of this booking. One person of a group is enough. |
| `409 BOOKING_NOT_CANCELLABLE` | The hold or the show is over, it was paid in this very moment, or an admin has refunded it. Read the booking: they may have a ticket. |
| `503 PAYMENT_PROVIDER_UNAVAILABLE` | We do not know whether the payment of the hold is closed, so nothing has changed. Try again after a moment. |

A repeat shows how the booking stands then, for example `REFUNDED`. **If Stripe refuses to pay back, the booking is `CONFIRMED` again**, without `refund`, and the customer gets a mail that the ticket is valid. Another cancel is then a new try. So do not tell them that it is gone before `refund.status` is `PAID_BACK`. That means that they have the money back, from us or through their bank; the bank can need some days more to show it.

## Tickets

`GET /bookings/{id}/tickets` has one ticket for each seat, because a group can arrive apart ([why](decisions/020_each_seat_has_its_own_ticket_code.md)):

```json
{ "items": [{ "seat": "F11", "code": "K7QMX2VTB9HRW4CENPJ8DYFA3G" }, { "seat": "F12", "code": "W3HDP9RKZ6TNVB2XQ8MYCJ4FEA" }] }
```

- **Draw the QR code yourself**, one for each seat, with `code` as its whole content: no address and no JSON around it.
- **Show the code as text below it**, with the name of the seat. If the scanner fails, somebody types it. It has no `0`, `O`, `1`, `I` and `L`, and small letters work too.
- **Whoever has the code can come in.** So keep it out of logs, links and error reports. The answer is sent with `Cache-Control: no-store`. The mail about the booking contains no code.

The booking has to be `CONFIRMED`, or `COMPLETED` after the show. Otherwise the answer is `409 NO_VALID_TICKET`. Then read the booking and show what it says, not an old QR code:

| Booking is | Show |
|---|---|
| `HELD` | Not paid yet, or "confirming" |
| `REFUND_INITIATED` | "Refund is running, the ticket is not valid". Do not delete it from the list: if the refund is refused, the booking is `CONFIRMED` again and **the same codes are valid again** |
| `REFUNDED`, `REFUND_REQUIRED` | No ticket any more, the money is back or on its way |
| `CONFIRMED`, but the show is cancelled | "The show is cancelled". The refund begins within minutes |

## Own bookings

`GET /bookings` and `GET /bookings/{id}` name the movie, the theatre with its address, the screen, the start and the seats, so a ticket needs no other call. They keep working after the show or the theatre was deleted.

If the customer gets money back instead of the ticket, `refund` has the amount and a `status`: `RUNNING` or `PAID_BACK`. `RUNNING` can take days, and there is nothing to do but to wait. A [second charge](failure-recovery.md#charged-twice) that goes back is not shown, because the ticket stays valid.

## Admin requests

Admins reach only the theatres they were given, and the owner too needs access to a theatre before working in it. Whatever belongs to another theatre answers 404, like one that does not exist. All admin requests need an [authenticator app](#authenticator-app).

**Becoming an admin:** the owner creates an invitation with `theaterIds`, and optionally a `note` and an `email`. With an email, the code goes there; without one, the answer contains it, only this once. The person signs in with any account and sends `{"code": "..."}` to `/invitations/accept` within 7 days. A customer is then logged out everywhere and signs in again as an admin.

**Removing an admin**, or taking one theatre away, also ends older invitations for this person, for all theatres: `/invitations/accept` answers `404 INVITATION_NOT_FOUND`. A new invitation works. An open code still works for every *other* account, so look at the list in the answer of `DELETE /owner/admins/{userId}` and revoke what you do not know.

### From an empty theatre to a show on sale

[Getting started](getting-started.md#2-open-a-cinema) has these calls ready to copy.

1. **The owner creates the theatre** with its `timeZone`, and gives an admin access: `PUT /owner/theaters/{theaterId}/admins/{userId}`. The admin finds the user ID in `GET /me`.
2. **Seat types**, such as Premium. They belong to one theatre and have no price themselves.
3. **A screen, then its seat plan.** The whole plan is sent at once, at most 1000 seats, in the shape in which it is read. A row has one or two capital letters, and a seat a number from 1 to 999.
4. **The price list**, also as a whole, at most 500 lines. A line has a seat type and a price, and may be limited to a movie, a screen or some weekdays. For each seat type the best line counts: one for the movie beats one for the screen, that beats one for weekdays, and that beats the general one. The weekday is the one in the time zone of the theatre.
5. **A movie.** All theatres share one list, so search it first. Only the owner changes or deletes movies.
6. **Shows:** `POST /admin/screens/{id}/showtimes` makes one draft for each start time, or none if one is not possible. The end follows from the movie, and the break of the theatre comes on top before the next show can begin.
7. **Look at the draft, then set its status to `ACTIVE`.** Each seat type needs a price, otherwise the answer is `409 PRICE_MISSING`.

**A show has copies of the seats and prices** ([why](decisions/017_a_show_copies_its_seats_and_prices.md)). A new seat plan or price list counts for the shows that are created afterwards.

| Change of a show | Possible |
|---|---|
| Movie, start, language, format; deleting it | Only while there is no booking, not even one that has ended |
| Its prices | Also on sale. New holds get the new price, bookings keep theirs. |
| `holdMinutes`, 5 to 15 | Until it begins, for new holds. Send it alone. |
| Blocked seats, the whole list of seats that are not for sale | For seats that nobody holds or has bought. A seat that is not in the list is on sale again. |
| Another screen | Never. Delete it and create a new one. |

**Changes need a `version`.** Send the one that you have read. If somebody was faster, the answer is `409 VERSION_OUTDATED`: read again, and repeat the change. The seat plan has the version of its screen, and the price list the one of its theatre.

In a `PATCH`, a missing field stays as it is, and `null` empties a field that may be empty: a rule of a theatre then goes back to the default of the platform. Deleting hides things, so old bookings keep their names. A theatre, screen or movie with a coming show cannot be deleted, and a cancelled show counts until its end. A cancelled show itself cannot be changed or deleted.

The title of a movie and the name of a screen may have at most 9 digits, because customers read them in our mails and a longer number could be a phone number.

### At the door

`POST /admin/theaters/{id}/check-ins` with `{"code": "..."}` lets one person in, once. The answer says where to send them: `movie`, `screen`, `startTime` and `seat`, and nothing about the customer. The door is open from one hour before the start until the end of the show. It needs an admin of this theatre whose session has shown a code of the app once, but no fresh one for each scan.

| Answer | What to do at the door |
|---|---|
| `200` | Let them in. |
| `409 ALREADY_CHECKED_IN` | Somebody came in with it at `context.checkedInAt`, to the seat `context.seat`. If that was a moment ago and at this door, the first answer got lost: let them in. Otherwise it is a copy. |
| `409 NO_VALID_TICKET` | The money goes back or was paid back, or the show is cancelled. |
| `409 CHECK_IN_CLOSED` | Too early, or the show is over: `context.opensAt` and `context.closesAt`. |
| `404 TICKET_NOT_FOUND` | Unknown, or a ticket for another theatre. The answer does not tell which. |
| `503 CONCURRENCY_FAILURE` | The booking is locked at this moment. Scan again. |

An entry cannot be taken back. A customer who was blocked still gets in with a ticket that is paid.

### Refunds

`POST /admin/bookings/{id}/refund` with `{"reason": "..."}` (10 to 500 characters) and an `Idempotency-Key`. It pays the full amount back and releases the seats. Only confirmed or completed bookings can be refunded. The limit for customers does not count here.

If the show has begun, the first answer is `409 WARNING_NOT_CONFIRMED`. Show `context.warning`, and send the request again with `"understood": true` and the same key.

If somebody has come in with a ticket of this booking, the refund needs **both** `"understood": true` and `"understoodCheckIn": true`. The warning says so. Do not send the second one before it was asked for: somebody can come in after the admin has read another warning, and then this one has to be shown too.

```json
{ "bookingId": "<uuid>", "refundId": "<uuid>", "status": "SUCCEEDED", "amount": { "amount": "250.00", "currency": "INR" } }
```

| Answer | Meaning |
|---|---|
| `200`, `SUCCEEDED` | Stripe has paid the money back. The seats are free. |
| `202`, `IN_PROGRESS` | Stripe is not finished, or its answer was unclear. We go on by ourselves, and the seats stay sold until the end. **Do not ask with a new key.** The header `Location` names the booking: read it to see how the refund stands. |
| `200`, `NEEDS_PERSON` | It did not work, and we have sent an alert. |
| `502 PAYMENT_GATEWAY_PERMANENT_ERROR` | Stripe refused. Nothing was paid, and the ticket is valid again. To try once more, use a new key. |

### Pausing and cancelling a show

| | Pause | Cancel |
|---|---|---|
| Request | `PATCH /admin/showtimes/{id}/status` with `{"status": "PAUSED", "reason": "..."}` | `POST /admin/showtimes/{id}/cancel` with `{"reason": "TECHNICAL_PROBLEM", "note": "..."}` |
| Possible | On sale, and nobody has a ticket or waits for the money of one, otherwise `409 SHOWTIME_HAS_SOLD_TICKETS` | On sale or paused, until its end, also with sold tickets. A draft is deleted instead. |
| Held seats | Free at once | A job frees them |
| Tickets | There are none | A job pays all of them back in full, and customers get a mail |
| Way back | `{"status": "ACTIVE"}`, until the show begins | None |

The `reason` for cancelling is `TECHNICAL_PROBLEM`, `MOVIE_NOT_AVAILABLE`, `CINEMA_CLOSED` or `OTHER`. **Customers read a sentence of ours for it in their mail.** The `note`, at most 500 characters, is only for the admin log, and `OTHER` needs one. Cancelling needs a code of the app from the last 5 minutes.

The answer to cancelling has the `showtime` and `waitingBookings`: how many held and paid bookings the job ends now. It does not wait for the job. To see how far it is, read the bookings of the show and the refunds of the theatre. The screen is free for another show at once.

`ACTIVE` puts a draft on sale too. It needs no `reason`.

### Repeating admin requests

Refunds, changes of the status and cancelling a show need an `Idempotency-Key`: a UUID that you choose for each action and repeat when you retry. A repeated change of the status, or a repeated cancelling, gets its first answer again. A repeated refund shows how the refund stands now, without asking Stripe again. The same key for anything else gives `422 IDEMPOTENCY_CONFLICT`. After 24 hours the first answer of a pause is gone, and the same key gets a 409.

Pausing or cancelling a show, or giving it new prices, waits for customers who are booking at that moment. Normally that is less than a second. If somebody keeps the show locked, the answer comes after 13 to 25 seconds: `503 CONCURRENCY_FAILURE`, and nothing has changed. Repeat it.

### Looking up bookings, refunds and the log

A refund names its `kind` (who or what caused it), its `status`, and the `nextStep` for a person. Go by `nextStep`:

| `nextStep` | What to do |
|---|---|
| `NOTHING` | It is finished. |
| `WAIT` | We go on by ourselves. That can take up to 45 days if Stripe has accepted it. |
| `CAN_REFUND_AGAIN` | Stripe refused, and the ticket is valid. A new refund with a new key is possible. |
| `SETTLE_BY_HAND` | We still owe the money, as much as `stillOwed` says. The owner [settles it](#settling-a-refund-by-hand). |

| Who sees it | What |
|---|---|
| Admins, in lists | The name of a customer, never the email |
| Admins, in one single booking | The email too |
| Only the owner, in `GET /owner/refunds`, `/owner/disputes` and `/owner/audit-log` | IDs of the payment provider. In texts for admins they are replaced by `(ID hidden)`. |

If somebody has deleted their account, `deleted` is true, and name and email are left out. The bookings and refunds stay. In the log and in refunds, the ID `00000000-0000-0000-0000-000000000000` is the system itself.

After a theatre was deleted, its admins can still read and refund single bookings, but not its lists.

### Blocking a customer

For the owner, below `/owner/users`. `GET ?email=` finds only the whole address, in capitals or not. The answer has the `id`, and `comingTickets`: valid tickets for shows that are not over, one for each seat.

`POST /{userId}/disable` with a `reason` (up to 500 characters, which only the owner reads) ends all sessions at once. No login and no new password works any more. **Paid tickets stay valid at the door**, and an unpaid booking runs out by itself. The customer gets no mail about it. `POST /{userId}/enable` undoes it, and the person has to log in again. Repeating either one changes nothing, also not the reason.

Both work only for customers, otherwise the answer is `409 USER_IS_NOT_CUSTOMER`. Remove an admin as admin first. Both requests need a code of the app from the last 5 minutes.

### Settling a refund by hand

For a refund with `SETTLE_BY_HAND`, after the owner has paid the customer in another way. [Operations](operations.md#who-is-still-owed-money) says what to check before.

`POST /owner/refunds/{id}/settle` with `{"how": "BANK_TRANSFER", "reference": "..."}`. `how` is `BANK_TRANSFER`, `CASH`, `PROVIDER_DASHBOARD`, `OTHER`, or `DISPUTE` if nobody has paid because the customer has the money through the bank. `reference` names the payment; it is only required for `PROVIDER_DASHBOARD`, where it has to be the ID of the refund and nothing else. Needs a code of the app from the last 5 minutes, and no key.

| Answer | Meaning |
|---|---|
| `200`, `SETTLED` | Saved. The booking is `REFUNDED`, its seats are free, and the customer gets a mail that says who has paid. After a second charge, the ticket stays as it is. |
| `200`, `ALREADY_PAID` | The payment provider has paid everything after all, in one refund or in several, and that was saved instead. If you have paid too, the customer has the money twice. |
| `409 WARNING_NOT_CONFIRMED` | Show `context.warning`. The provider has paid a part already: `context.alreadyPaid` and `context.rest`. Pay only the rest, then send the request again with `"understood": true`. Or the customer disputes the payment: then it needs `"understoodDispute": true`, always for `DISPUTE`. One does not replace the other, so do not send the second one before it was asked for. |
| `409 DISPUTE_COVERS_TOO_LITTLE` | The disputes have not given the customer all of it. Pay `context.stillOwed` first. |
| `409 REFERENCE_COVERS_TOO_LITTLE` | The refund that `reference` names has failed, or it is a part that was counted before. `context.stillOwed` is still missing. |
| `409 REFUND_NOT_OPEN_FOR_SETTLING` | It is still running, finished, or settled already; `context.status` says which. |
| `503 PAYMENT_PROVIDER_UNAVAILABLE` | The provider still works on it or gives no clear answer. Nothing has changed. Try again later, and do not pay a second time. |

## Error codes

| Status | Code | When |
|---|---|---|
| 400 | `INVALID_REQUEST` | A field is missing or wrong; `errors` names it |
| 400 | `MALFORMED_REQUEST` | The body is not valid JSON, or a value has the wrong type, such as `"true"` for a boolean |
| 400 | `MISSING_REQUEST_PARAMETER`, `API_ERROR` | A parameter or header is missing or has the wrong form |
| 400 | `SEATS_NOT_FOUND` | The show has no such seats |
| 400 | `INVALID_SEAT_PLAN`, `INVALID_PRICES` | `context` names the seats or lines that are wrong; nothing was saved |
| 400 | `INVALID_START_TIME` | A show must begin in the future, and at most a year ahead |
| 400 | `INVALID_STATUS_TRANSITION` | A showtime can only be set to `ACTIVE` or `PAUSED` |
| 400 | `INVALID_WEBHOOK_SIGNATURE` | The call does not come from Stripe |
| 400 | `CODE_INVALID` | A code from a mail is wrong, expired, used or was tried too often |
| 400 | `SECOND_FACTOR_INVALID` | A code of the app is wrong or was used before |
| 400 | `PASSWORD_LEAKED`, `WRONG_PASSWORD` | The new password is on a public list; the current one is wrong |
| 401 | `UNAUTHORIZED` | No token, an expired token, or a session that has ended |
| 401 | `LOGIN_FAILED`, `GOOGLE_LOGIN_FAILED` | The login did not work; the reason is not told |
| 401 | `INVALID_REFRESH_TOKEN` | Unknown, expired or already used, or its session has ended; sign in again |
| 403 | `ACCESS_DENIED` | The role is not enough |
| 403 | `SECOND_FACTOR_REQUIRED`, `SECOND_FACTOR_SETUP_REQUIRED` | A code of the authenticator app is missing or too old; the account has no app |
| 403 | `PROOF_REQUIRED` | Prove first that the account is yours; `context.proof` says [how](#proving-that-it-is-you) |
| 404 | `BOOKING_NOT_FOUND`, `SHOWTIME_NOT_FOUND` | It does not exist, or the caller may not see it |
| 404 | `THEATER_NOT_FOUND`, `SCREEN_NOT_FOUND`, `SEAT_TYPE_NOT_FOUND`, `MOVIE_NOT_FOUND` | It does not exist, was deleted, or the caller may not see it |
| 404 | `PAYMENT_NOT_FOUND` | Nothing was paid for this booking, so there is nothing to refund |
| 404 | `REFUND_NOT_FOUND`, `USER_NOT_FOUND`, `SESSION_NOT_FOUND` | It does not exist |
| 404 | `TICKET_NOT_FOUND` | No such ticket, or it is for another theatre |
| 404 | `EXTERNAL_LOGIN_NOT_FOUND` | Your account has no such login |
| 404 | `INVITATION_NOT_FOUND` | Unknown, expired, used, revoked, or older than the day when this person lost rights |
| 404 | `GOOGLE_LOGIN_NOT_AVAILABLE` | This server has no client ID of Google |
| 404 | `RESOURCE_NOT_FOUND` | There is no such path |
| 405, 406, 415 | `METHOD_NOT_ALLOWED`, `NOT_ACCEPTABLE`, `UNSUPPORTED_MEDIA_TYPE` | Wrong method or format |
| 409 | `SEAT_ALREADY_BOOKED` | A seat is held, sold or blocked |
| 409 | `PRICE_CHANGED`, `SHOW_CHANGED` | The price or the start is not what the customer saw; nothing was held |
| 409 | `UNPAID_BOOKING_EXISTS`, `TOO_MANY_SEATS` | One unpaid booking in a show, and not more seats than the theatre allows |
| 409 | `SHOWTIME_CLOSED`, `SHOWTIME_STARTED` | The showtime is not on sale |
| 409 | `BOOKING_NOT_PAYABLE` | The hold is over, or the booking is paid already |
| 409 | `BOOKING_NOT_CANCELLABLE` | The hold is over, or the booking was refunded in another way |
| 409 | `TOO_LATE_TO_CANCEL` | It is a ticket, and the show begins too soon |
| 409 | `NO_VALID_TICKET` | The booking is not paid, its money goes back, or the show is cancelled |
| 409 | `ALREADY_CHECKED_IN` | Somebody has come in with this ticket, or with one of the booking that should be cancelled |
| 409 | `CHECK_IN_CLOSED` | Too early for this show, or it is over |
| 409 | `INVALID_REFUND_STATE` | The booking is neither confirmed nor completed |
| 409 | `REFUND_NOT_OPEN_FOR_SETTLING` | The refund does not wait for a person |
| 409 | `DISPUTE_COVERS_TOO_LITTLE`, `REFERENCE_COVERS_TOO_LITTLE` | What should close the refund has not paid all of it; `context.stillOwed` is missing |
| 409 | `EMAIL_ALREADY_EXISTS` | Somebody else has confirmed this email first |
| 409 | `ACCOUNT_STILL_NEEDED` | The account cannot be deleted yet; `context.neededFor` names each reason |
| 409 | `LAST_WAY_TO_LOG_IN` | Nothing else would open the account |
| 409 | `USER_IS_NOT_CUSTOMER` | Admins and the owner cannot be blocked |
| 409 | `INVITATION_ALREADY_ACCEPTED`, `OWNER_CANNOT_ACCEPT_INVITATION` | The invitation was used and cannot be revoked; the owner gives access to themselves instead |
| 409 | `USER_IS_NOT_ADMIN` | Only admins can be removed or get a theatre |
| 409 | `WARNING_NOT_CONFIRMED` | Read `context.warning`, then repeat with `"understood": true`, after an entry also with `"understoodCheckIn": true`, and for a disputed payment with `"understoodDispute": true` |
| 409 | `CANNOT_BE_SWITCHED_OFF` | An admin or the owner must keep this |
| 409 | `AUTHENTICATOR_SETUP_OVER` | Step 2 of connecting an app is missing or too long ago |
| 409 | `SHOWTIME_ALREADY_PAUSED`, `SHOWTIME_HAS_SOLD_TICKETS` | The showtime cannot be paused |
| 409 | `SHOWTIME_ALREADY_CANCELLED`, `SHOWTIME_IS_OVER` | A cancelled showtime cannot be changed any more; one that has ended cannot be cancelled |
| 409 | `SHOWTIME_NOT_DRAFT`, `PRICE_MISSING` | The showtime is on sale already or cancelled, or cannot go on sale; `context` names the seat types without a price |
| 409 | `SHOWTIME_HAS_BOOKINGS` | Somebody has booked, so the show stays as it was announced |
| 409 | `SHOWTIMES_OVERLAP`, `SCREEN_WITHOUT_SEATS` | The screen is not free then; it has no seat plan |
| 409 | `VERSION_OUTDATED` | Somebody else has changed it. Read it again. |
| 409 | `NAME_TAKEN` | There is one with this name already |
| 409 | `HAS_COMING_SHOWS`, `HAS_OPEN_REFUNDS`, `SEAT_TYPE_IN_USE` | It cannot be deleted while something needs it |
| 409 | `DATA_INTEGRITY_VIOLATION` | The request contradicts stored data |
| 408 | `REQUEST_TOO_SLOW` | The body did not arrive within about 20 seconds, or nothing came for 10 seconds |
| 413 | `REQUEST_TOO_LARGE` | More than 64 KB, 256 KB below `/admin/`, or 512 KB for a webhook |
| 422 | `IDEMPOTENCY_CONFLICT` | The key belongs to another request |
| 429 | `TOO_MANY_ATTEMPTS` | Wait as long as `Retry-After` says |
| 500 | `INTERNAL_ERROR` | Our fault. Report the request ID. |
| 502 | `PAYMENT_GATEWAY_PERMANENT_ERROR` | Stripe refused a refund or to open a payment, and nothing was paid |
| 503 | `PAYMENT_PROVIDER_UNAVAILABLE` | Stripe gave no clear answer when a payment was opened or closed, or a refund was settled. Nothing has changed. Repeat. |
| 503 | `CONCURRENCY_FAILURE` | Rows stayed locked too long, or another request changed them first. Repeat, with the same key if there is one. |
| 503 | `SERVER_BUSY`, `NO_MORE_MAILS_TODAY` | All connections to the database are in use, or too many passwords are checked at once; the mails of today are used up. `Retry-After` says how long to wait. |

A path that does not exist answers 401 without a token, so that nobody can explore the API from outside.

## Stripe webhook

Stripe calls `POST /webhooks/stripe`. Each payment provider has an address of its own. The signature in `Stripe-Signature` is checked against the raw body, so a proxy must not change it.

| Event | Effect |
|---|---|
| `payment_intent.succeeded` | The booking is confirmed, or [recovered](failure-recovery.md#late-payments) if the hold had run out. If the customer had cancelled, or the show is cancelled, the money goes back. If the amount or the currency is wrong, there is no ticket and a person is told. Another payment than the one we opened is [paid back](failure-recovery.md#charged-twice). |
| `payment_intent.payment_failed` | The payment is marked as failed and the try is stored; the hold stays until it runs out, and the customer can try again |
| `refund.created`, `refund.updated`, `refund.failed` | The refund is finished, refused, or [given to a person](failure-recovery.md#while-money-goes-back). One that was made in Stripe's dashboard for a payment of ours sends an alert. |
| `charge.dispute.created`, `.updated`, `.closed`, `.funds_withdrawn`, `.funds_reinstated` | The [dispute](operations.md#a-customer-disputes-a-payment-at-the-bank) is stored and the owner is told. The ticket does not change. |
| Anything else, or a payment without `metadata.paymentId` | Accepted and ignored |

The payment intents that we open carry our payment ID as `metadata.paymentId`. Refunds that we make carry `metadata.refundId`.

| Answer | Meaning |
|---|---|
| `200` | The event is done, now or earlier. The same event may arrive several times and is worked on once. An event that we cannot read also gets 200, and a person is told, because a repeat would not help. |
| `400` | The signature is wrong. Nothing is stored. |
| `413` | More than 512 KB. Nothing is stored, but our log names it. |
| `500`, `503` | Nothing was saved. Stripe sends the event again. |
