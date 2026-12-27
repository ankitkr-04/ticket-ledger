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
| `POST /auth/logout` | Signed in | 204 |
| `POST /bookings` | Signed in | 201, the booking |
| `POST /admin/bookings/{id}/refund` | Admin of the theatre | 200, the refund |
| `PATCH /admin/showtimes/{id}/status` | Admin of the theatre | 200, what was released |
| `POST /webhooks/payment` | Stripe only | 200, empty |

> **You cannot pay through this API yet.** A booking creates a payment record, but nothing opens the payment at Stripe, so `payment.clientSecret` is always `null`. Reading, listing and cancelling bookings, and browsing showtimes and seats, are also missing. See the [roadmap](roadmap.md).

## Every answer looks the same

```json
{
  "success": true,
  "data": { },
  "meta": { "timestamp": "2026-12-27T05:09:59Z", "requestId": "48ac6b1e-f5f0-41c3-b71b-2fed500c8d53" }
}
```

If something went wrong, `error` takes the place of `data`:

```json
{
  "success": false,
  "error": {
    "code": "SEAT_ALREADY_BOOKED",
    "message": "Selected seats are already booked",
    "requestId": "48ac6b1e-f5f0-41c3-b71b-2fed500c8d53",
    "context": { "rejectedSeatIds": ["01937b5c-a555-7000-8000-555555555551"] }
  },
  "meta": { "timestamp": "2026-12-27T05:09:59Z", "requestId": "48ac6b1e-f5f0-41c3-b71b-2fed500c8d53" }
}
```

- Decide by `error.code`. Codes stay the same; messages may change.
- `context` is only there when it helps, for example with the field names of a failed validation.
- The request ID is also in the header `X-Request-ID`. Show it to users who need support, because it is in our log.
- Answers without a body (204, and 200 to Stripe) have no envelope.

## Signing in

`POST /auth/register` or `/auth/login` returns two tokens:

```json
{ "access_token": "eyJ...", "refresh_token": "q3Jf...", "token_type": "Bearer", "expires_in": 900000 }
```

| | Access token | Refresh token |
|---|---|---|
| Use | `Authorization: Bearer <token>` on each request | Only for `POST /auth/refresh` |
| Lifetime | 15 minutes | 7 days |
| Can be revoked | No, it runs out | Yes, by logout |

`expires_in` is in **milliseconds**.

**Each refresh token works once.** `/auth/refresh` takes `{"refreshToken": "..."}` and returns a new pair; store both. If a used token comes back, we assume that it was stolen and revoke all refresh tokens of that user. So never refresh from two places at the same time: let one request refresh while the others wait.

Registration accepts `email`, `password` (8 to 128 characters), and optionally `fullName`, `profileImageUrl` and `role` (`CUSTOMER` or `ADMIN`). A new admin has no access to any theatre.

## Holding seats

```http
POST /api/v1/bookings
Authorization: Bearer eyJ...
Idempotency-Key: 6f1c1c1e-5c0a-4a36-9f0e-0b8d1f8f3a10

{ "showtimeId": "<uuid>", "seatIds": ["<uuid>", "<uuid>"] }
```

You get all seats or none, 1 to 10 at a time. The answer contains the booking with status `HELD`, the seats with their prices, the total, and `expiresAt`. The hold lasts 15 minutes and is not extended.

### Retry safely with the idempotency key

Networks fail after the server has done the work. The key makes a repeat harmless:

1. Create one UUID for each booking the user wants to make.
2. Send the same key **and the same body** each time you retry.
3. If the first request succeeded, you get its answer again and no second booking. The answer is the one from back then, so the status is `HELD` even if the booking was confirmed since.

The same key with a different body gives `409 IDEMPOTENCY_CONFLICT`. After a request that failed, the key is still free and may be used again.

### What to do with an error

| Answer | What it means for your user |
|---|---|
| `409 SEAT_ALREADY_BOOKED` | Someone was faster. `context.rejectedSeatIds` names the seats. Let the user choose others and use a **new** key. |
| `503 CONCURRENCY_FAILURE` | Too many people want these seats right now. Wait a moment and repeat with the **same** key. |
| `400 SHOWTIME_CLOSED`, `SHOWTIME_STARTED` | The show is not on sale. Do not retry. |
| `400 SEATS_NOT_FOUND`, `INVALID_SHOWTIME_SEATS` | Your seat map is out of date, or the same seat was sent twice. |

## Admin requests

Admins reach only the theatres they were given. Everything else answers `403 THEATER_ACCESS_DENIED`.

**Refund:** `POST /admin/bookings/{id}/refund` with `{"reason": "..."}` (10 to 500 characters) and an `Idempotency-Key`. It pays the full amount back and releases the seats. Only confirmed or completed bookings can be refunded. After `502 PAYMENT_GATEWAY_ERROR` the booking is still confirmed, so you can try again.

**Pause a showtime:** `PATCH /admin/showtimes/{id}/status` with `{"status": "PAUSED", "reason": "..."}` and an `Idempotency-Key`. It stops the sale and releases seats that are only held. If tickets were sold, the answer is `409 SHOWTIME_HAS_SOLD_TICKETS`: refund them first. There is no way back to `ACTIVE` yet.

These two endpoints do not replay an earlier answer. A repeated request that already worked answers with an error such as `INVALID_REFUND_STATE` or `SHOWTIME_ALREADY_PAUSED`.

## Error codes

| Status | Code | When |
|---|---|---|
| 400 | `INVALID_REQUEST` | A field is missing or wrong; `context` names it |
| 400 | `MALFORMED_REQUEST` | The body is not valid JSON |
| 400 | `MISSING_REQUEST_PARAMETER`, `API_ERROR` | A parameter or header is missing or has the wrong form |
| 400 | `SEATS_NOT_FOUND`, `INVALID_SHOWTIME_SEATS` | Seats are unknown or belong to another showtime |
| 400 | `SHOWTIME_CLOSED`, `SHOWTIME_STARTED` | The showtime is not on sale |
| 400 | `INVALID_REFUND_STATE` | The booking is neither confirmed nor completed |
| 400 | `INVALID_STATUS_TRANSITION` | A showtime can only be set to `PAUSED` |
| 400 | `INVALID_WEBHOOK_SIGNATURE` | The call does not come from Stripe |
| 401 | `UNAUTHORIZED` | No token, an expired token, or a wrong password |
| 401 | `INVALID_REFRESH_TOKEN` | Unknown, expired or already used; sign in again |
| 403 | `ACCESS_DENIED` | The role is not enough |
| 403 | `THEATER_ACCESS_DENIED` | The admin does not manage this theatre |
| 403 | `ROLE_REGISTRATION_NOT_ALLOWED` | `OWNER` cannot be chosen at registration |
| 404 | `BOOKING_NOT_FOUND`, `PAYMENT_NOT_FOUND`, `SHOWTIME_NOT_FOUND`, `SCREEN_NOT_FOUND`, `USER_NOT_FOUND` | It does not exist |
| 404 | `RESOURCE_NOT_FOUND` | There is no such path |
| 405, 406, 415 | `METHOD_NOT_ALLOWED`, `NOT_ACCEPTABLE`, `UNSUPPORTED_MEDIA_TYPE` | Wrong method or format |
| 409 | `SEAT_ALREADY_BOOKED` | A seat is held or sold |
| 409 | `IDEMPOTENCY_CONFLICT` | The key belongs to another request |
| 409 | `EMAIL_ALREADY_EXISTS` | The email has an account |
| 409 | `SHOWTIME_ALREADY_PAUSED`, `SHOWTIME_HAS_SOLD_TICKETS` | The showtime cannot be paused |
| 409 | `DATA_INTEGRITY_VIOLATION` | The request contradicts stored data |
| 500 | `INTERNAL_ERROR` | Our fault. Report the request ID. |
| 502 | `PAYMENT_GATEWAY_ERROR` | Stripe did not answer. Try again later. |
| 502 | `PAYMENT_GATEWAY_PERMANENT_ERROR` | Stripe refused. Trying again does not help. |
| 503 | `CONCURRENCY_FAILURE` | Rows stayed locked too long. Repeat with the same key. |

A path that does not exist answers 401 without a token, so that nobody can explore the API from outside.

## Stripe webhook

Stripe calls `POST /webhooks/payment`. The signature in `Stripe-Signature` is checked against the raw body, so a proxy must not change it.

| Event | Effect |
|---|---|
| `payment_intent.succeeded` | The booking is confirmed, or [recovered](failure-recovery.md) if the hold had run out |
| `payment_intent.payment_failed` | The payment is marked as failed; the hold stays until it runs out |
| Anything else | Accepted and ignored |

The payment intent must carry our payment ID as `metadata.paymentId`. The same event may arrive several times.
