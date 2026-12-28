# Failure recovery

What TicketLedger does when a client, a server, the network or Stripe fails. For developers who change these paths, and for whoever has to explain what happened to a booking.

Three promises hold in every case:

1. **The database decides.** A booking is confirmed when its row says so, not when an email was sent.
2. **Nobody loses a seat to a late payment.** Whoever has the seat when a hold is over keeps it. The late payer gets the money back.
3. **Money we owe stays visible.** Each refund is a row in the table `refunds`, saved before Stripe is asked. It is `SUCCEEDED` only after Stripe has said so.

## What can go wrong

### While seats are held

| What happens | What we do |
|---|---|
| Two people want the same seat | The seat rows are locked. One gets 201, the others 409. |
| A lock takes longer than 3 seconds, or a deadlock | Up to 3 retries with growing pauses, then 503. The client repeats with the same key. |
| The server dies before the commit | PostgreSQL rolls back. Nothing was held. |
| The server dies after the commit, before the answer | The client repeats with the same key and gets the stored answer. |
| The same request arrives twice at once | The second waits for the first and gets the same answer. |

### While the customer pays

| What happens | What we do |
|---|---|
| The customer leaves | The hold runs out, and a job releases the seats 30 to 90 seconds later. |
| The payment fails | The hold stays until it runs out. We store the Stripe ID, so the job can ask later whether another try worked. |
| The webhook never arrives | The job asks Stripe before it expires a booking, and confirms it if it was paid. See the note below. |
| The webhook arrives twice, also at the same time | The table `webhook_events` knows each event. The second one waits for the first, gets 200 and changes nothing. |
| Two different events say the same | The payment row is locked, and a payment that already succeeded is left alone. |
| We cannot work on a webhook now, because a row is locked | Nothing is saved, also not the event. Stripe gets 503 and sends it again. |
| The webhook has another API version | We read it anyway. If that fails, Stripe gets 200 and a person is told. |
| The payment is not one of ours | Without our payment ID it is ignored. With an ID that we do not have, a person is told. |
| The amount or the currency is wrong | No ticket, and the seats are released. The refund is stored as `NEEDS_PERSON`, and a person is told once. We do not pay back by ourselves, because this should never happen. |
| The account of the customer is deleted | No ticket. The seats are released, and the money goes back by itself. |
| The booking is neither held nor expired | The payment is recorded, and a person is told. |
| "Failed" arrives after "succeeded" | It is ignored. |
| The payment succeeds after the hold ran out | [The seats if all are still free, otherwise the money back.](#late-payments) |

> The job can only ask Stripe about payments whose Stripe ID we know. That ID is stored when the first webhook about the payment arrives, also if it failed, because [opening a payment](roadmap.md#1-pay-for-a-booking) is not built yet. Until then a lost webhook is not noticed.

### While money goes back

| What happens | What we do |
|---|---|
| Stripe does not answer, or answers with something that is not a clear no, such as 401, 409, 429 or 5xx | We do not know if the customer was paid. The refund stays `OPEN`, the admin gets 202, and a job goes on. |
| Stripe accepts the refund but is not finished | `PENDING`, and the admin gets 202. This can take 45 days if our balance at Stripe is too low. After 24 hours a person is told once. |
| Stripe refuses an admin refund, or it fails | `REFUSED`: the ticket is valid again, the admin is told and may try again with a new key. If the show began in the meantime, a person decides. |
| Stripe refuses an automatic refund, or it fails | `NEEDS_PERSON`: this customer has no ticket, so we still owe the money. |
| No clear answer for 24 hours | `NEEDS_PERSON`, and a person is told. An admin's booking becomes `REFUND_FAILED` and keeps its seats. |
| The server dies at any moment | The row is in the table. The job goes on with it once the reservation of two minutes is over. If many refunds wait, that takes longer. |
| Stripe has paid, but we could not save it | The row stays open. The next attempt finds the refund at Stripe and saves it. |
| Stripe says "already refunded" | We look the refund up and take its real status. |
| Somebody refunds the payment in Stripe's dashboard first | Each attempt looks for a refund before it asks for one, so nothing is paid twice. |
| The money comes back weeks after a refund worked | Stripe reports it, and the refund becomes `NEEDS_PERSON`. The seats stay with whoever has them now. |
| The request, the job and another server work at once | An attempt reserves the row for two minutes. Only one gets it. |
| Stripe's messages arrive twice or in the wrong order | A refund that has failed never counts as paid again. Everything else that is finished stays as it is. |

An attempt first asks Stripe which refunds the payment has, and sends the refund only if there is none. It uses **one Stripe idempotency key for the whole life of a refund**. Stripe may forget a key after 24 hours, so from 23 hours after the first call we only look and send nothing more. The pauses between attempts start at a minute and double up to an hour. Why it works like this: [decision 010](decisions/010_refunds_are_stored_and_repeated.md).

### Around it

| What happens | What we do |
|---|---|
| Sending an email fails | The booking is not affected. The email is lost, also if it was an alert. The [metric](operations.md#watching-it) and the table still show the refund, and `webhook_events` the messages that need a person. |
| Several servers run the same job | A lock in the table `shedlock` lets one of them work. |
| A server dies while it runs a job | The lock ends after 10 minutes at most, and another server takes over. |

## Late payments

Anna holds a seat, pays slowly, and her hold runs out. The seat is released and Ben takes it. Then Stripe tells us that Anna has paid.

Ben keeps the seat, also if he only holds it and has not paid yet. Anna gets her seats only if nobody has taken any of them.

```mermaid
flowchart TD
    A[Anna's payment succeeds after her hold ran out] --> B[Lock the payment, her booking, the showtime, her seats]
    B --> C{Is the showtime on sale and every seat free?}
    C -->|Yes| D[Anna: CONFIRMED, seats SOLD]
    C -->|No| E[Anna: REFUND_REQUIRED]
    E -->|Stripe has paid it back| F[Anna: REFUNDED]
    E -->|refused, or unclear for a day| G[Anna: REFUND_REQUIRED_MANUAL]
```

- **All or nothing:** if one of several seats is taken, Anna gets all of the money back and no seat.
- **Paused or begun:** the money always goes back, also if the seats are free.
- **The refund is saved with the decision and sent after the commit.** So a slow Stripe never keeps the seats locked, and a server that stops loses nothing.
- **Traces:** `system_cancellation_reason` of the booking says why, and the audit log has an entry `AUTO_RECLAMATION_CONFLICT`.

The 30 seconds that we wait after a hold ran out exist to make this rare. The reasons are in [decision 008](decisions/008_late_payments_never_displace.md).

## Where this is tested

| Test class | Covers |
|---|---|
| `ConcurrencyIntegrationTest` | Simultaneous bookings, repeated requests, lock timeouts |
| `SeatOwnershipIntegrationTest` | Late payments, seats during a refund, pausing against booking, the lock order, the database guard |
| `BookingCleanupIntegrationTest` | Holds that run out, asking Stripe first, the 30 seconds |
| `AdminRefundIntegrationTest` | What an admin is told, repeated and simultaneous requests, twelve refunds with ten connections |
| `RefundProcessingIntegrationTest` | Timeouts, lost servers, the 24 hours, alerts, one bad row among good ones |
| `WebhookIntegrationTest` | Messages about payments: twice, at once, unreadable, over a wrong amount, for a deleted customer |
| `RefundEventIntegrationTest` | Stripe's messages: twice, in any order, and a failure after a success |
| `StripePaymentGatewayRefundTest` | Which of Stripe's answers is a no, and which is unclear |
