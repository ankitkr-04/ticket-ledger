# Decision 021: The application logs in to the database with few rights of its own

Decided on 2027-01-02.

## The question

Flyway has to create and change tables. The application only reads and changes rows. As long as both use the same user of the database, a hole in the application can also drop a table, and with the user that Docker makes, everything else in the database too. Who may do what, and who makes sure that it stays so?

## The decision

1. **Two users.** Flyway uses `DB_USER`, the owner of the tables. The application uses `DB_APP_USER`.
2. **The application may read, insert, update and delete rows, and nothing else.** It cannot empty, change or create tables, nor read the history of Flyway.
3. **The rights are given anew at each start**, after the migrations, also if there was nothing to migrate. Whatever the user had before is taken away first, in the same transaction.
4. **The start stops if the user could do more:** if it is the owner, has special rights, belongs to another role or owns something. It also stops if the application is logged in as somebody else, which a user inside `DB_URL` would cause.
5. **Without `DB_APP_PASSWORD` nothing starts.** The application never falls back to the owner.
6. A script makes the user, [application-user.sh](../../docker/application-user.sh). The application does not do it, because it would need the right to make users.

## Why

- **A mistake costs less.** Whoever gets a statement of their own into the application still cannot drop a table or change a migration.
- **No table is forgotten.** The rights count for all tables that are there after the migrations, so a new migration needs no line about them.
- **No right is left over.** A right that somebody gave by hand for a moment is gone after the next start.
- **In one transaction**, because other servers may be running. They see the old rights or the new ones, never none.
- **No superuser is needed**, so it works where nobody gets one: Flyway needs only the owner of the database and its tables.

## What it costs

- Two more variables. A database from before needs the script once.
- One more connection at the start, because Flyway has its own. The time limits of the application do not count there, so they are set a second time.
- The application can still change and delete all rows. This protects the tables, not what is in them.
- Tests that empty or change tables need the owner.

## Considered and not chosen

- **One user for both:** nothing to set up, but each hole in the application reaches everything.
- **Giving the rights in a migration:** it runs once, so each later table would need its own line, and a forgotten one shows only when the application fails.
- **An SQL file that Flyway runs after each migration:** Flyway puts the name of the user into the text without quoting it. In Java, PostgreSQL quotes it.

## How it is kept

`ApplicationRights` checks the user and gives the rights, and `ApplicationLogin` asks the database who the application is before the first request or job. All integration tests run as this user, so a missing right is noticed. `DatabaseUsersIntegrationTest` tries what is forbidden, adds a table, and starts with users that may do too much. How to make the user on a server is in [operations](../operations.md#the-two-users-of-the-database).
