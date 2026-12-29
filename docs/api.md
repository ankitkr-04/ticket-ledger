# API guide

For developers who call TicketLedger from an app, a website or another service.

Base path: `/api/v1`. Bodies are JSON. Times are UTC in ISO 8601, IDs are UUIDs.

This page explains how to work with the API. For every field, open Swagger on a server with the `dev` profile: `/swagger-ui/index.html`, or `/v3/api-docs` for the OpenAPI file.

## Endpoints

| Method and path | Who | Success |
|---|---|---|
| `POST /auth/register` | Anyone | 201, tokens |
| `POST /auth/login` | Anyone | 200, tokens |
| `POST /auth/refresh` | Anyone with a refresh token | 200, new tokens |
| `POST /auth/logout` | Signed in | 204, this device or all of them are logged out |
| `POST /bookings` | Signed in | 201, the booking |
| `GET /bookings/{id}` | Its customer | 200, the booking |
| `POST /bookings/{id}/payment` | Its customer | 200, what the frontend needs to pay |
| `POST /admin/bookings/{id}/refund` | Admin of the theatre | 200 or 202, the refund |
| `PATCH /admin/showtimes/{id}/status` | Admin of the theatre | 200, what was released |
| `POST /webhooks/stripe` | Stripe only | 200, empty |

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

## Signing in

`POST /auth/register` or `/auth/login` returns two tokens:

```json
{ "accessToken": "eyJ...", "refreshToken": "q3Jf...", "tokenType": "Bearer", "expiresIn": 900 }
```

| | Access token | Refresh token |
|---|---|---|
| Use | `Authorization: Bearer <token>` on each request | Only for `POST /auth/refresh` |
| Lifetime | 15 minutes | 7 days for customers, 12 hours for the roles `ADMIN` and `OWNER` |
| Ends at once by logout | Yes | Yes |

`expiresIn` is in seconds.

**A login is a session**, one for each device. Every request checks that it is still open. It ends for good 30 days after the login of a customer, and 12 hours after that of an admin or owner, however often you refresh. No token lives longer than its session. After that, or if an account is disabled or deleted, the answer is 401 and the user has to log in again.

**Each refresh token works once.** `/auth/refresh` takes `{"refreshToken": "..."}` and returns a new pair; store both. If a used token comes back while its session is open, we assume that it was stolen and end the session. For an admin or owner, all sessions end. So never refresh from two places at the same time: let one request refresh while the others wait.

**Logging out:** `POST /auth/logout` without a body ends the session of the access token. With `{"allDevices": true}` it ends all sessions of the user.

An email is the same in upper and lower case, and spaces around it are ignored.

Registration accepts `email`, `password` (8 to 128 characters), and optionally `fullName`, `profileImageUrl` and `role` (`CUSTOMER` or `ADMIN`). A new admin has no access to any theatre.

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
| `400 SEATS_NOT_FOUND`, `INVALID_SHOWTIME_SEATS` | Your seat map is out of date, or the same seat was sent twice. |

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

Admins reach only the theatres they were given. Everything else answers `403 THEATER_ACCESS_DENIED`.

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
| 401 | `UNAUTHORIZED` | No token, an expired token, a session that has ended, or a wrong password |
| 401 | `INVALID_REFRESH_TOKEN` | Unknown, expired or already used, or its session has ended; sign in again |
| 403 | `ACCESS_DENIED` | The role is not enough |
| 403 | `THEATER_ACCESS_DENIED` | The admin does not manage this theatre |
| 403 | `ROLE_REGISTRATION_NOT_ALLOWED` | `OWNER` cannot be chosen at registration |
| 404 | `BOOKING_NOT_FOUND`, `PAYMENT_NOT_FOUND`, `SHOWTIME_NOT_FOUND`, `SCREEN_NOT_FOUND`, `USER_NOT_FOUND` | It does not exist |
| 404 | `RESOURCE_NOT_FOUND` | There is no such path |
| 405, 406, 415 | `METHOD_NOT_ALLOWED`, `NOT_ACCEPTABLE`, `UNSUPPORTED_MEDIA_TYPE` | Wrong method or format |
| 409 | `SEAT_ALREADY_BOOKED` | A seat is held or sold |
| 409 | `SHOWTIME_CLOSED`, `SHOWTIME_STARTED` | The showtime is not on sale |
| 409 | `BOOKING_NOT_PAYABLE` | The hold is over, or the booking is paid already |
| 409 | `INVALID_REFUND_STATE` | The booking is neither confirmed nor completed |
| 409 | `EMAIL_ALREADY_EXISTS` | The email has an account |
| 409 | `SHOWTIME_ALREADY_PAUSED`, `SHOWTIME_HAS_SOLD_TICKETS` | The showtime cannot be paused |
| 409 | `DATA_INTEGRITY_VIOLATION` | The request contradicts stored data |
| 422 | `IDEMPOTENCY_CONFLICT` | The key belongs to another request |
| 500 | `INTERNAL_ERROR` | Our fault. Report the request ID. |
| 502 | `PAYMENT_GATEWAY_PERMANENT_ERROR` | Stripe refused a refund or to open a payment, and nothing was paid |
| 503 | `PAYMENT_PROVIDER_UNAVAILABLE` | Stripe did not answer when the payment was opened. Repeat. |
| 503 | `CONCURRENCY_FAILURE` | Rows stayed locked too long, or another request changed them first. Repeat with the same key. |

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
| `500`, `503` | Nothing was saved. Stripe sends the event again. |
