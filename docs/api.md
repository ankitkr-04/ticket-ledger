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

**Bookings and admin work**

| Method and path | Who | Success |
|---|---|---|
| `POST /bookings` | Signed in | 201, the booking |
| `GET /bookings/{id}` | Its customer | 200, the booking |
| `POST /bookings/{id}/payment` | Its customer | 200, what the frontend needs to pay |
| `POST /invitations/accept` | Signed in, not the owner | 204, the account is an admin now |
| `POST /admin/bookings/{id}/refund` | Admin of the theatre | 200 or 202, the refund |
| `PATCH /admin/showtimes/{id}/status` | Admin of the theatre | 200, what was released |
| `POST /webhooks/stripe` | Stripe only | 200, empty |

**Rights**, all below `/owner` and only for the role `OWNER`

| Method and path | Success |
|---|---|
| `POST /invitations` | 201, the invitation, with its code if it does not go out by mail |
| `GET /invitations`, `DELETE /invitations/{id}` | 200, 204 |
| `GET /admins`, `DELETE /admins/{userId}` | 200, 204; a removed admin is a customer again |
| `PUT`, `DELETE /theaters/{theaterId}/admins/{userId}` | 204, access to one theatre is given or taken away |
| `DELETE /users/{userId}/authenticator` | 204, for somebody who has lost the phone and the recovery codes |
| `GET /security-events` | 200, who changed rights, and what looks like an attack |

> Listing and cancelling bookings, and browsing showtimes and seats, are missing. See the [roadmap](roadmap.md).

## Answers and errors

A successful answer is the thing itself, without a wrapper ([why](decisions/009_shape_of_answers_and_errors.md)). Fields of a booking that have no value yet are left out. Money always names its currency, and the amount is text, so that no digit is lost:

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
  "context": { "rejectedSeatIds": ["01937b5c-a555-7000-8000-555555555551"] }
}
```

- Decide by `code`. Codes stay the same; the text in `detail` may change.
- `context` is only there when it helps.
- `INVALID_REQUEST` has `errors` instead, one entry for each problem: `{"field": "email", "message": "..."}`.
- Every answer names its request in the header `X-Request-ID`. Show it to users who need support, because it is in our log.

**Lists** look like `{"items": [...], "nextCursor": "..."}`, newest first, at most 100 items. To get the next page, send `nextCursor` as the parameter `cursor`. On the last page it is left out.

A body may have 64 KB at most, otherwise the answer is `413 REQUEST_TOO_LARGE`.

## Creating an account

An account exists only after its email is confirmed ([why](decisions/014_an_account_needs_a_confirmed_email.md)).

1. `POST /auth/register` with `email`, `password`, and optionally `fullName` and `profileImageUrl`. The answer is a `registrationId`. **It is the same if the email has an account already**; then the mail says so and contains no code.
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
| A refund, and every change below `/owner/` | From the last 5 minutes |
| Changing the password, replacing or removing the app, new recovery codes, accepting an invitation, switching mails or the question at the login off | From the last 5 minutes, if the account has an app |
| Everything else | No |

If it is missing or too old, the answer is `403 SECOND_FACTOR_REQUIRED`. Ask for a code, send it, and repeat the request.

**At the login:** customers with an app are asked at each login, admins only if they want (`PUT /auth/authenticator` with `{"askAtLogin": true}`). Then the login answers `secondFactorRequired: true`, and its tokens open nothing yet. Send the code to `/auth/second-factor` with the access token within 5 minutes, then refresh to get new tokens.

### Too many attempts

`429 TOO_MANY_ATTEMPTS` says in the header `Retry-After` how many seconds to wait. During a pause, a right password is refused too.

| Counted | Limit |
|---|---|
| Wrong passwords for one account from one address | 5, then pauses that grow from 1 to 15 minutes |
| Wrong passwords for one account from everywhere | 50 in an hour, then 15 minutes |
| Wrong passwords, wrong codes from mails and refused tokens of Google, from one address | 100 in 15 minutes, then 15 minutes |
| Wrong codes of an app, and wrong recovery codes, of one user | 5, then pauses that grow from 1 to 15 minutes |
| Asking for a code by mail | In an hour 3 for one email from one address, 6 for one email, 20 from one address. In 24 hours 40 from one network (one IPv4 address, or a /48 of IPv6) |

`503 NO_MORE_MAILS_TODAY` means that no more codes of this kind go out before 00:00 UTC. New people reach this limit earlier than a forgotten password does. `503 SERVER_BUSY` means that too many passwords are checked at once; repeat after a moment.

## Holding seats

```http
POST /api/v1/bookings
Authorization: Bearer eyJ...
Idempotency-Key: 6f1c1c1e-5c0a-4a36-9f0e-0b8d1f8f3a10

{ "showtimeId": "<uuid>", "seatIds": ["<uuid>", "<uuid>"] }
```

You get all seats or none, 1 to 10 at a time. The answer contains the booking with status `HELD`, the seats with their prices, the total, and `expiresAt`. The hold lasts 10 minutes and is not extended. Now [open the payment](#paying).

### Retry safely with the idempotency key

Networks fail after the server has done the work. The key makes a repeat harmless:

1. Create one UUID for each booking the user wants to make.
2. Send the same key **and the same body** each time you retry.
3. If the first request succeeded, you get its answer again and no second booking. The answer is the one from back then, so the status is `HELD` even if the booking was confirmed since.

The same key with a different body gives `422 IDEMPOTENCY_CONFLICT`. After a request that failed, the key is still free and may be used again.

### What to do with an error

| Answer | What it means for your user |
|---|---|
| `409 SEAT_ALREADY_BOOKED` | Someone was faster. `context.rejectedSeatIds` names the seats. Let the user choose others and use a **new** key. |
| `503 CONCURRENCY_FAILURE` | Too many people want these seats right now. Wait a moment and repeat with the **same** key. |
| `409 SHOWTIME_CLOSED`, `SHOWTIME_STARTED` | The show is not on sale. Do not retry. |
| `400 SEATS_NOT_FOUND`, `INVALID_SHOWTIME_SEATS` | Your seat map is out of date, so load it again. |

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

## Admin requests

Admins reach only the theatres they were given, and the owner too needs access to a theatre before working in it. A booking or showtime of another theatre answers 404, like one that does not exist. All admin requests need an [authenticator app](#authenticator-app).

**Becoming an admin:** the owner creates an invitation with `theaterIds`, and optionally a `note` and an `email`. With an email, the code goes there; without one, the answer contains it, only this once. The person signs in with any account and sends `{"code": "..."}` to `/invitations/accept` within 7 days. A customer is then logged out everywhere and signs in again as an admin.

**Refund:** `POST /admin/bookings/{id}/refund` with `{"reason": "..."}` (10 to 500 characters) and an `Idempotency-Key`. It pays the full amount back and releases the seats. Only confirmed or completed bookings can be refunded.

```json
{ "bookingId": "<uuid>", "refundId": "<uuid>", "status": "SUCCEEDED", "amount": { "amount": "250.00", "currency": "INR" } }
```

| Answer | Meaning |
|---|---|
| `200`, `SUCCEEDED` | Stripe has paid the money back. The seats are free. |
| `202`, `IN_PROGRESS` | Stripe is not finished, or its answer was unclear. We go on by ourselves, and the seats stay sold until the end. **Do not ask with a new key.** Repeat the request with the same key to see how it stands. |
| `200`, `NEEDS_PERSON` | It did not work, and we have sent an alert. |
| `502 PAYMENT_GATEWAY_PERMANENT_ERROR` | Stripe refused. Nothing was paid, and the ticket is valid again. To try once more, use a new key. |

**Pause a showtime:** `PATCH /admin/showtimes/{id}/status` with `{"status": "PAUSED", "reason": "..."}` and an `Idempotency-Key`. It stops the sale and releases seats that are only held. If tickets were sold or a refund is not finished, the answer is `409 SHOWTIME_HAS_SOLD_TICKETS`: refund them first, and wait until the money is paid back. There is no way back to `ACTIVE` yet.

For both, the `Idempotency-Key` is a UUID that you choose for each action and repeat when you retry. A repeated pause gets its first answer again. A repeated refund shows how the refund stands now, without asking Stripe again. The same key for anything else gives `422 IDEMPOTENCY_CONFLICT`.

## Error codes

| Status | Code | When |
|---|---|---|
| 400 | `INVALID_REQUEST` | A field is missing or wrong; `errors` names it |
| 400 | `MALFORMED_REQUEST` | The body is not valid JSON, or a value has the wrong type, such as `"true"` for a boolean |
| 400 | `MISSING_REQUEST_PARAMETER`, `API_ERROR` | A parameter or header is missing or has the wrong form |
| 400 | `SEATS_NOT_FOUND`, `INVALID_SHOWTIME_SEATS` | Seats are unknown or belong to another showtime |
| 400 | `INVALID_STATUS_TRANSITION` | A showtime can only be set to `PAUSED` |
| 400 | `INVALID_WEBHOOK_SIGNATURE` | The call does not come from Stripe |
| 400 | `CODE_INVALID` | A code from a mail is wrong, expired, used or was tried too often |
| 400 | `SECOND_FACTOR_INVALID` | A code of the app is wrong or was used before |
| 400 | `PASSWORD_LEAKED`, `WRONG_PASSWORD` | The new password is on a public list; the current one is wrong |
| 401 | `UNAUTHORIZED` | No token, an expired token, or a session that has ended |
| 401 | `LOGIN_FAILED`, `GOOGLE_LOGIN_FAILED` | The login did not work; the reason is not told |
| 401 | `INVALID_REFRESH_TOKEN` | Unknown, expired or already used, or its session has ended; sign in again |
| 403 | `ACCESS_DENIED` | The role is not enough |
| 403 | `SECOND_FACTOR_REQUIRED`, `SECOND_FACTOR_SETUP_REQUIRED` | A code of the authenticator app is missing or too old; the account has no app |
| 404 | `BOOKING_NOT_FOUND`, `SHOWTIME_NOT_FOUND` | It does not exist, or the caller may not see it |
| 404 | `PAYMENT_NOT_FOUND`, `THEATER_NOT_FOUND`, `USER_NOT_FOUND`, `SESSION_NOT_FOUND` | It does not exist |
| 404 | `INVITATION_NOT_FOUND` | Unknown, expired, used or revoked |
| 404 | `GOOGLE_LOGIN_NOT_AVAILABLE` | This server has no client ID of Google |
| 404 | `RESOURCE_NOT_FOUND` | There is no such path |
| 405, 406, 415 | `METHOD_NOT_ALLOWED`, `NOT_ACCEPTABLE`, `UNSUPPORTED_MEDIA_TYPE` | Wrong method or format |
| 409 | `SEAT_ALREADY_BOOKED` | A seat is held or sold |
| 409 | `SHOWTIME_CLOSED`, `SHOWTIME_STARTED` | The showtime is not on sale |
| 409 | `BOOKING_NOT_PAYABLE` | The hold is over, or the booking is paid already |
| 409 | `INVALID_REFUND_STATE` | The booking is neither confirmed nor completed |
| 409 | `EMAIL_ALREADY_EXISTS` | Another registration for this email was confirmed first |
| 409 | `INVITATION_ALREADY_ACCEPTED`, `OWNER_CANNOT_ACCEPT_INVITATION` | The invitation was used and cannot be revoked; the owner gives access to themselves instead |
| 409 | `USER_IS_NOT_ADMIN` | Only admins can be removed or get a theatre |
| 409 | `WARNING_NOT_CONFIRMED` | Read `context.warning`, then repeat with `"understood": true` |
| 409 | `CANNOT_BE_SWITCHED_OFF` | An admin or the owner must keep this |
| 409 | `AUTHENTICATOR_SETUP_OVER` | Step 2 of connecting an app is missing or too long ago |
| 409 | `SHOWTIME_ALREADY_PAUSED`, `SHOWTIME_HAS_SOLD_TICKETS` | The showtime cannot be paused |
| 409 | `DATA_INTEGRITY_VIOLATION` | The request contradicts stored data |
| 413 | `REQUEST_TOO_LARGE` | More than 64 KB, or 512 KB for a webhook |
| 422 | `IDEMPOTENCY_CONFLICT` | The key belongs to another request |
| 429 | `TOO_MANY_ATTEMPTS` | Wait as long as `Retry-After` says |
| 500 | `INTERNAL_ERROR` | Our fault. Report the request ID. |
| 502 | `PAYMENT_GATEWAY_PERMANENT_ERROR` | Stripe refused a refund or to open a payment, and nothing was paid |
| 503 | `PAYMENT_PROVIDER_UNAVAILABLE` | Stripe did not answer when the payment was opened. Repeat. |
| 503 | `CONCURRENCY_FAILURE` | Rows stayed locked too long, or another request changed them first. Repeat, with the same key if there is one. |
| 503 | `SERVER_BUSY`, `NO_MORE_MAILS_TODAY` | Too many passwords are checked at once; the mails of today are used up. `Retry-After` says how long to wait. |

A path that does not exist answers 401 without a token, so that nobody can explore the API from outside.

## Stripe webhook

Stripe calls `POST /webhooks/stripe`. Each payment provider has an address of its own. The signature in `Stripe-Signature` is checked against the raw body, so a proxy must not change it.

| Event | Effect |
|---|---|
| `payment_intent.succeeded` | The booking is confirmed, or [recovered](failure-recovery.md) if the hold had run out. If the amount or the currency is wrong, there is no ticket and a person is told. Another payment than the one we opened is [paid back](failure-recovery.md#charged-twice). |
| `payment_intent.payment_failed` | The payment is marked as failed and the try is stored; the hold stays until it runs out, and the customer can try again |
| `refund.created`, `refund.updated`, `refund.failed` | The refund is finished, refused, or [given to a person](failure-recovery.md#while-money-goes-back). One that was made in Stripe's dashboard for a payment of ours sends an alert. |
| Anything else, or a payment without `metadata.paymentId` | Accepted and ignored |

The payment intents that we open carry our payment ID as `metadata.paymentId`. Refunds that we make carry `metadata.refundId`.

| Answer | Meaning |
|---|---|
| `200` | The event is done, now or earlier. The same event may arrive several times and is worked on once. An event that we cannot read also gets 200, and a person is told, because a repeat would not help. |
| `400` | The signature is wrong. Nothing is stored. |
| `413` | More than 512 KB. Nothing is stored, but our log names it. |
| `500`, `503` | Nothing was saved. Stripe sends the event again. |
