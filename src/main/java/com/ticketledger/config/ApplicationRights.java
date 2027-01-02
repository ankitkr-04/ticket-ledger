package com.ticketledger.config;

import java.util.List;

import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

/**
 * Decides what the application may do in the database: read and change rows, but no tables, and nothing in the history
 * of Flyway. Given again at each start, also if there is nothing to migrate, so that no new table can be forgotten.
 *
 * <p>Needs no superuser, only the owner of the database and its tables.
 */
@Component
@RequiredArgsConstructor
public class ApplicationRights implements Callback {

    /** Any number that nothing else in this database locks. */
    private static final long LOCK_ID = 7_345_003;

    /** PostgreSQL puts the names in, because %I quotes them. */
    private static final String RIGHTS = """
            SELECT format(statement, current_schema(), ?::text, ?::text)
            FROM unnest(ARRAY[
                'GRANT USAGE ON SCHEMA %1$I TO %2$I',
                'GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA %1$I TO %2$I',
                'REVOKE ALL ON %1$I.%3$I FROM %2$I'
            ]) WITH ORDINALITY AS rights (statement, position)
            ORDER BY position
            """;

    private final DatabaseProperties properties;

    @Override
    public String getCallbackName() {
        return "ApplicationRights";
    }

    @Override
    public boolean supports(Event event, Context context) {
        return event == Event.BEFORE_MIGRATE || event == Event.AFTER_MIGRATE;
    }

    @Override
    public boolean canHandleInTransaction(Event event, Context context) {
        return true;
    }

    @Override
    public void handle(Event event, Context context) {
        var db = new JdbcTemplate(new SingleConnectionDataSource(context.getConnection(), true));
        checkUser(db);
        if (event == Event.AFTER_MIGRATE) {
            giveRights(db, context.getConfiguration().getTable());
        }
    }

    private void checkUser(JdbcTemplate db) {
        String user = properties.applicationUser();
        List<Boolean> mayDoAll = db.queryForList(
                "SELECT pg_has_role(rolname, current_user, 'MEMBER') FROM pg_roles WHERE rolname = ?",
                Boolean.class,
                user);
        if (mayDoAll.isEmpty()) {
            throw new IllegalStateException("The database has no user " + user + ", which the application logs in with."
                    + " docker/application-user.sh makes it and says how to run it");
        }
        if (mayDoAll.contains(true)) {
            throw new IllegalStateException("The application must not log in to the database as " + user
                    + ", because this user may change and delete tables. Set DB_APP_USER to one of its own");
        }
    }

    private void giveRights(JdbcTemplate db, String history) {
        // PostgreSQL refuses it if two servers that start at the same moment do this at once.
        db.query("SELECT pg_advisory_xact_lock(?)", row -> {}, LOCK_ID);
        db.queryForList(RIGHTS, String.class, properties.applicationUser(), history)
                .forEach(db::execute);
    }
}
