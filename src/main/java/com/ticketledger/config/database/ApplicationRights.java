package com.ticketledger.config.database;

import java.util.List;

import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Component;

import com.ticketledger.config.properties.DatabaseProperties;

import lombok.RequiredArgsConstructor;

/**
 * Decides what the application may do in the database: read and change rows, but no tables, and nothing in the history
 * of Flyway. Decided again at each start, also if there is nothing to migrate: no new table can be forgotten, and no
 * right from before stays. All in one transaction, so servers that run meanwhile never miss a right.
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
                'REVOKE ALL ON ALL TABLES IN SCHEMA %1$I FROM %2$I',
                'REVOKE ALL ON SCHEMA %1$I FROM %2$I',
                'GRANT USAGE ON SCHEMA %1$I TO %2$I',
                'GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA %1$I TO %2$I',
                'REVOKE ALL ON %1$I.%3$I FROM %2$I'
            ]) WITH ORDINALITY AS rights (statement, position)
            ORDER BY position
            """;

    /** Rights that the statements above cannot take away. Whoever owns a table may also drop it. */
    private static final String HAS_MORE_RIGHTS = """
            SELECT rolname = current_user OR rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls
                OR EXISTS (SELECT FROM pg_auth_members WHERE member = r.oid)
                OR EXISTS (SELECT FROM pg_shdepend
                           WHERE refclassid = 'pg_authid'::regclass AND refobjid = r.oid AND deptype = 'o')
            FROM pg_roles r WHERE rolname = ?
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
        List<Boolean> hasMoreRights = db.queryForList(HAS_MORE_RIGHTS, Boolean.class, user);
        if (hasMoreRights.isEmpty()) {
            throw new IllegalStateException("The database has no user " + user + ", which the application logs in with."
                    + " docker/application-user.sh makes it and says how to run it");
        }
        if (hasMoreRights.contains(true)) {
            throw new IllegalStateException("The application must not log in to the database as " + user
                    + ": this user has special rights, belongs to another role, or owns something."
                    + " Set DB_APP_USER to a user that is only for the application");
        }
    }

    private void giveRights(JdbcTemplate db, String history) {
        // PostgreSQL refuses it if two servers that start at the same moment do this at once.
        db.query("SELECT pg_advisory_xact_lock(?)", row -> {}, LOCK_ID);
        db.queryForList(RIGHTS, String.class, properties.applicationUser(), history)
                .forEach(db::execute);
    }
}
