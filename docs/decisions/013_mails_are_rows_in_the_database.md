# Decision 013: Mails are rows in the database

Decided on 2026-12-29. Replaces the delivery guarantee of [decision 004](004_event_driven_notifications.md), which sent mails after the commit and could lose them.

## The question

A customer has paid, and the booking is saved. If the application stops in the next moment, nobody sends the confirmation, and nobody knows that it is missing. For an alert about money this is worse. But a mail server that is slow or away must never hold a payment up or undo it. How does a mail become as reliable as the change that it tells about?

## The decision

1. **A mail is a row in `mails`, saved in the transaction of the change.** There is either both or neither.
2. **It is sent after the commit**, by the same application, outside of every transaction. A job sends what is left, each minute.
3. **An attempt reserves the row for five minutes.** So two servers do not send it at the same time, and a server that dies blocks nothing.
4. **Trying ends 48 hours after the first attempt**, with pauses from a minute to an hour. Then the mail is `GAVE_UP`, visible in the table, the log and a metric. Only an address that does not exist ends at once.
5. **A text with a code is not stored.** The row only says which code is meant, and the text is written [when the mail goes out](014_an_account_needs_a_confirmed_email.md).
6. **We speak plain SMTP.** In development, all mails go into a mailbox on the same computer. Real sending has to be chosen with `MAIL_DELIVERY=real`, which is the default only in production.

## Why

- **One commit decides.** A database and a mail server cannot commit together. A row next to the change needs nothing new.
- **A double mail is better than a lost one.** If we die between sending and saving, the mail goes out twice, with the same `Message-ID`.
- **The table must not refuse a mail**, because that would undo the payment. So its texts have no longest length, and there is no list of allowed kinds.
- **SMTP** works with every mail service. Changing it means other settings and no other code.
- **Local by default**, because a mail to an invented address comes back, and mail services close accounts with many of those.

## What it costs

- Each mail is a few more writes, and one more job.
- The texts, with addresses in them, stay in the database for 30 days, or 90 if they were given up. Mails about codes go after a day.
- `SENT` means that the mail service took it. Whether it arrived is not known here.

## Considered and not chosen

- **Sending after the commit without a row:** simple, but a stop in that moment loses the mail without a trace.
- **Sending inside the transaction:** a slow mail server would hold locks on seats, and a rollback cannot call a mail back.
- **A message broker:** the message has to get there after the commit too, so it needs the same table, and one more server to run.
- **The HTTP interface of one mail service, with its templates:** ties the code to this service, and the finished text would not be ours.

## How it is kept

`MailOutbox` is the only code that writes and finishes these rows, and `MailDelivery` the only one that talks to the mail server. `MailIntegrationTest` books and refunds without a mail server, lets two servers send at once, and sends the mail of an application that stopped.
