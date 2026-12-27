# Decision 009: Plain answers, standard errors

Decided on 2026-12-27. Replaces the envelope and the page numbers of [architecture 005](../architecture/005_api_contracts.md) and the error format of [architecture 006](../architecture/006_error_handling.md). How to work with the format is in the [API guide](../api.md#answers-and-errors).

## The question

Every answer with a body used to be wrapped: `success`, then `data` or `error`, then `meta` with the time and the request ID. What should a client get instead, when a request works and when it fails?

## The decision

1. **A successful answer is the thing itself**, without a wrapper.
2. **An error follows the standard [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457.html)** (`application/problem+json`). We add `code` and `requestId`, `context` where details help, and `errors` with each wrong field after a failed validation.
3. **The status tells what is wrong.** 400: the request itself. 409: only the present state forbids it, for example because the seat is taken. 422: the idempotency key was already used for a different request.
4. **Money is `{"amount": "250.00", "currency": "INR"}`**, with the amount as text.
5. Names are camelCase and durations are in seconds. `clientSecret` and other fields that were always empty are gone.
6. A list will be `{"items": [...], "nextCursor": "..."}`, paged by the last ID, at most 100 items. This is only agreed: **no endpoint returns a list like this yet**.

## Why

- The wrapper repeated what HTTP already says: `success` was the status again, and the request ID is also in the header `X-Request-ID`.
- The standard allows extra fields, so `code` and `requestId` fit in. Spring already has a class for it, `ProblemDetail`.
- Many clients read a JSON number as a binary fraction, which can change an amount. Text stays as it is.
- The old format misled clients. A paused showtime answered 400, as if the request were wrong. Tokens used `snake_case` and milliseconds, bookings camelCase.

## What it costs

- Clients turn the amount into a decimal type before they calculate.
- Success and error have different bodies, so a client checks the status before it reads the body.
- A general library for RFC 9457 does not know our `code`. The client reads that field itself.
- The old format broke, without a new version of the API. That was possible because there is no release and no client yet. Later, such a change would break clients.

## Considered and not chosen

- **Keeping the wrapper:** one outer form for everything, but each client has to unwrap each answer and learns nothing new from it.
- **Money as a JSON number:** shorter, but then the client's JSON library decides whether the amount stays exact.

## How it is kept

`ApiShapeIntegrationTest` reads tokens, bookings, refunds and errors as plain JSON. It fails if a field is renamed, a status changes or an amount becomes a number. `Problem` builds the body of every error, also when Spring or the security filters refuse a request. The OpenAPI description documents it as the schema `Problem`.
