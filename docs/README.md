# TicketLedger documentation

Pick the page that matches what you want to do. These pages describe the code as it is today; what is missing is in the [roadmap](roadmap.md). They are short on purpose and grow with the project.

| You want to | Read |
|---|---|
| Run the project and change code | [Getting started](getting-started.md) |
| Call the API from an app or a frontend | [API guide](api.md) |
| Understand how a booking moves from hold to ticket | [Booking lifecycle](booking-lifecycle.md) |
| Know what happens when something breaks, or a mail does not arrive | [Failure recovery](failure-recovery.md) |
| Look up tables, constraints and indexes | [Database](database.md) |
| Deploy, configure, monitor or repair it | [Operations](operations.md) |
| Build the next feature | [Roadmap](roadmap.md) |

**New here?** Read [Booking lifecycle](booking-lifecycle.md) first. It explains the one idea that everything else depends on: which rows are locked, in which order.

## Design documents

[architecture/](architecture) and [decisions/](decisions) hold the design that was written before the code, including features that do not exist yet. They are good for reasons and plans. **Where they differ from the pages above, the pages above are right.** Decisions 008 to 015 and 017 to 021 are newer and right. 016 is agreed but not built. Known differences:

| Document | What is different today |
|---|---|
| [002 Lifecycle states](architecture/002_lifecycle_states.md) | Nobody is displaced any more, see [decision 008](decisions/008_late_payments_never_displace.md). A show is a draft, on sale, paused or cancelled; `INACTIVE` does not exist. The [lifecycle page](booking-lifecycle.md) has the real states. |
| [004 Database](architecture/004_database_schema.md) | There are no seat tiers. A theatre has seat types, seat plans and a price list, and a show has [copies of them](decisions/017_a_show_copies_its_seats_and_prices.md). The [database page](database.md) and the migrations are right. |
| [003 Sequence flows](architecture/003_sequence_flows.md) | Flow F is built in another way: a job completes the bookings, and the show keeps its state, because its times say that it is over. In flow E, the refund is saved first and sent after the commit, and the seats are free only when the money is paid back, see the [lifecycle page](booking-lifecycle.md#from-click-to-ticket). The payment is opened with a call of its own, see [decision 011](decisions/011_payments_are_closed_before_seats_are_freed.md), and the same call replaces flow A.1. |
| [005 API](architecture/005_api_contracts.md), [008 Admin API](architecture/008_admin_api_contracts.md) | Many endpoints are plans. The [API guide](api.md) lists the real ones. Answers have no envelope, see [decision 009](decisions/009_shape_of_answers_and_errors.md). Admin work also needs an [authenticator app](decisions/015_admin_work_needs_an_authenticator_app.md). |
| [006 Errors](architecture/006_error_handling.md) | The codes changed. The [API guide](api.md#error-codes) lists the real ones. The format changed too, see [decision 009](decisions/009_shape_of_answers_and_errors.md). |
| [001 Authentication](decisions/001_authentication_strategy.md) | Passwords use Argon2id instead of BCrypt. A login is a session in the database, and each request checks it, see [decision 012](decisions/012_sessions_are_checked_in_the_database.md). An account needs a [confirmed email](decisions/014_an_account_needs_a_confirmed_email.md). |
| [004 Notifications](decisions/004_event_driven_notifications.md) | A mail is saved with the change and is not lost any more, see [decision 013](decisions/013_mails_are_rows_in_the_database.md) |
| [003 Concurrency](decisions/003_concurrency_model.md) | Since Java 24, `synchronized` no longer pins a virtual thread |
| [005 Observability](decisions/005_observability_strategy.md) | There is one request ID per request, on each of its log lines, but no tracing and no JSON logs |

## Keeping this correct

- Change the page in the same commit as the behaviour.
- Do not copy lists that the code already holds. Link to the enum, the migration or Swagger.
- A decision record is not rewritten when the decision changes. Add a new one and link both.
- Write a decision record together with the change, and only for a choice that is hard to undo or that a new developer would ask about.
