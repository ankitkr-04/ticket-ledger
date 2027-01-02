package com.ticketledger.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.net.SocketTimeoutException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import javax.sql.DataSource;

import org.assertj.core.util.Throwables;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.ticketledger.config.ApplicationRights;
import com.ticketledger.config.DatabaseProperties;
import com.ticketledger.support.DatabaseOwner;
import com.ticketledger.support.IntegrationTest;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/** The application may change rows and nothing else. Migrations run as somebody else, with other time limits. */
@IntegrationTest
class DatabaseUsersIntegrationTest {

    private static final String MISSING_RIGHT = "42501";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Flyway flyway;

    @Autowired
    private DatabaseProperties application;

    @Autowired
    private DatabaseOwner owner;

    @Autowired
    private PostgreSQLContainer postgres;

    /** Also a table that the next migration brings is in the catalog. */
    @Test
    void applicationReadsAndWritesEachTable() {
        List<String> tables = jdbc.queryForList(
                "SELECT quote_ident(tablename) FROM pg_tables WHERE schemaname = 'public'"
                        + " AND tablename <> 'flyway_schema_history'",
                String.class);

        assertThat(tables).hasSizeGreaterThan(30);
        transaction.executeWithoutResult(status -> {
            for (String table : tables) {
                String column = jdbc.queryForObject(
                        "SELECT quote_ident(attname) FROM pg_attribute WHERE attrelid = ?::regclass AND attnum > 0"
                                + " AND NOT attisdropped AND attgenerated = '' LIMIT 1",
                        String.class,
                        table);
                for (String statement : List.of(
                        "SELECT count(*) FROM %1$s",
                        "INSERT INTO %1$s (%2$s) SELECT %2$s FROM %1$s WHERE FALSE",
                        "UPDATE %1$s SET %2$s = %2$s WHERE FALSE",
                        "DELETE FROM %1$s WHERE FALSE")) {
                    String sql = statement.formatted(table, column);
                    assertThatCode(() -> jdbc.execute(sql)).as(sql).doesNotThrowAnyException();
                }
            }
        });
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "TRUNCATE mails",
                "DROP TABLE mails",
                "ALTER TABLE mails ADD COLUMN more TEXT",
                "ALTER TABLE mails DISABLE TRIGGER ALL",
                "CREATE TABLE more (id INT)",
                "CREATE INDEX more ON mails (id)",
                "DROP SCHEMA public CASCADE",
                "SELECT count(*) FROM flyway_schema_history",
                "DELETE FROM flyway_schema_history",
                "CREATE ROLE more"
            })
    void applicationMayNotChangeTablesOrReadTheHistoryOfFlyway(String sql) {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("ticketledger_app");

        Throwable failure = catchThrowable(() -> transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbc.execute(sql);
        }));

        assertThat(failure).isNotNull();
        assertThat(Throwables.getRootCause(failure))
                .isInstanceOfSatisfying(
                        SQLException.class,
                        cause -> assertThat(cause.getSQLState()).isEqualTo(MISSING_RIGHT));
    }

    /** Like on a server, where the owner of the database is no superuser. */
    @Test
    void ownerWithoutOtherRightsIsEnoughForAllMigrationsAndANewTableIsNotForgotten() {
        String name = "Odd \"na'me; x";
        owner.execute("CREATE ROLE plain_owner LOGIN PASSWORD 'plain'");
        owner.execute("CREATE ROLE \"Odd \"\"na'me; x\"");
        owner.execute("CREATE DATABASE plain OWNER plain_owner");
        try {
            var plain = new DriverManagerDataSource(urlOf("plain"), "plain_owner", "plain");
            var db = new JdbcTemplate(plain);

            migrate(plain, name);
            db.execute("CREATE TABLE later (id INT)");
            assertThat(rightsOn("later", name, db)).isEmpty();
            migrate(plain, name);

            assertThat(rightsOn("later", name, db)).containsExactly("DELETE", "INSERT", "SELECT", "UPDATE");
            assertThat(rightsOn("bookings", name, db)).containsExactly("DELETE", "INSERT", "SELECT", "UPDATE");
            assertThat(rightsOn("flyway_schema_history", name, db)).isEmpty();
            assertThatThrownBy(() -> migrate(plain, "nobody"))
                    .hasStackTraceContaining("The database has no user nobody")
                    .hasStackTraceContaining("docker/application-user.sh");
            assertThatThrownBy(() -> migrate(plain, "plain_owner"))
                    .hasStackTraceContaining("must not log in to the database as plain_owner");
            assertThatThrownBy(() -> migrate(plain, postgres.getUsername()))
                    .as("a superuser")
                    .hasStackTraceContaining("must not log in to the database as " + postgres.getUsername());
        } finally {
            owner.execute("DROP DATABASE plain WITH (FORCE)");
            owner.execute("DROP ROLE plain_owner");
            owner.execute("DROP ROLE \"Odd \"\"na'me; x\"");
        }
    }

    @Test
    void onlyTheApplicationStopsWaitingForAnAnswerAndBothStopWaitingForALock() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            assertThat(connection.getNetworkTimeout()).isEqualTo(60_000);
        }
        try (Connection connection = flyway.getConfiguration().getDataSource().getConnection()) {
            assertThat(connection.getMetaData().getUserName()).isEqualTo(postgres.getUsername());
            assertThat(connection.getNetworkTimeout()).as("none").isZero();
        }
        Map<String, String> limits = new TreeMap<>();
        Flyway.configure()
                .configuration(flyway.getConfiguration())
                .callbacks(new LimitsOfFlyway(limits))
                .load()
                .validate();
        assertThat(limits)
                .containsEntry("lock_timeout", "3s")
                .containsEntry("idle_in_transaction_session_timeout", "30s");
    }

    @Test
    @Timeout(20)
    void queryWithoutAnAnswerEndsAfterTheLimit() {
        var settings = new HikariConfig();
        settings.setJdbcUrl(postgres.getJdbcUrl());
        settings.setUsername(application.applicationUser());
        settings.setPassword(application.applicationPassword());
        settings.getDataSourceProperties().putAll(((HikariDataSource) dataSource).getDataSourceProperties());
        settings.addDataSourceProperty("socketTimeout", "1");
        settings.setMaximumPoolSize(1);

        try (var pool = new HikariDataSource(settings)) {
            var db = new JdbcTemplate(pool);

            long begin = System.nanoTime();
            assertThatThrownBy(() -> db.execute("SELECT pg_sleep(15)"))
                    .hasRootCauseInstanceOf(SocketTimeoutException.class);

            assertThat(Duration.ofNanos(System.nanoTime() - begin))
                    .isBetween(Duration.ofMillis(900), Duration.ofSeconds(5));
            assertThat(db.queryForObject("SELECT 1", Integer.class))
                    .as("over a new connection")
                    .isEqualTo(1);
        }
    }

    private static List<String> rightsOn(String table, String user, JdbcTemplate db) {
        return db.queryForList("""
                SELECT r FROM unnest(ARRAY['SELECT', 'INSERT', 'UPDATE', 'DELETE', 'TRUNCATE', 'REFERENCES', 'TRIGGER',
                                           'MAINTAIN']) r
                WHERE has_table_privilege(?, ?::regclass, r) ORDER BY r
                """, String.class, user, table);
    }

    private void migrate(DataSource database, String applicationUser) {
        Flyway.configure()
                .configuration(flyway.getConfiguration())
                .dataSource(database)
                .callbacks(new ApplicationRights(new DatabaseProperties(applicationUser, "unused")))
                .load()
                .migrate();
    }

    private String urlOf(String database) {
        return postgres.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + database + "$1");
    }

    /** Asks on a connection that Flyway has opened itself. */
    private record LimitsOfFlyway(Map<String, String> limits) implements Callback {

        @Override
        public boolean supports(Event event, Context context) {
            return event == Event.AFTER_VALIDATE;
        }

        @Override
        public boolean canHandleInTransaction(Event event, Context context) {
            return true;
        }

        @Override
        public void handle(Event event, Context context) {
            var db = new JdbcTemplate(new SingleConnectionDataSource(context.getConnection(), true));
            for (String name : List.of("lock_timeout", "idle_in_transaction_session_timeout")) {
                limits.put(name, db.queryForObject("SHOW " + name, String.class));
            }
        }

        @Override
        public String getCallbackName() {
            return "LimitsOfFlyway";
        }
    }
}
