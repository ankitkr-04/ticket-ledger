package com.ticketledger.integration.technical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.net.SocketTimeoutException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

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
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.ticketledger.config.database.ApplicationLogin;
import com.ticketledger.config.database.ApplicationRights;
import com.ticketledger.config.properties.DatabaseProperties;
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
    void rightsFromBeforeAreGoneAfterTheStart() {
        owner.execute("GRANT ALL ON ALL TABLES IN SCHEMA public TO ticketledger_app");
        owner.execute("GRANT UPDATE (success) ON flyway_schema_history TO ticketledger_app");
        owner.execute("GRANT CREATE ON SCHEMA public TO ticketledger_app");

        flyway.migrate();

        assertThat(rightsOn("mails", "ticketledger_app", jdbc)).containsExactly("DELETE", "INSERT", "SELECT", "UPDATE");
        assertThat(rightsOn("flyway_schema_history", "ticketledger_app", jdbc)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT has_any_column_privilege('flyway_schema_history', 'UPDATE')"
                                + " OR has_schema_privilege('public', 'CREATE')",
                        Boolean.class))
                .isFalse();
    }

    /** They belong to one transaction, so another server that runs sees either the old rights or the new ones. */
    @Test
    void serverThatRunsMeanwhileNeverMissesARight() throws Exception {
        var done = new AtomicBoolean();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Integer> other = executor.submit(() -> {
                int statements = 0;
                while (!done.get()) {
                    jdbc.queryForObject("SELECT count(*) FROM theaters", Integer.class);
                    jdbc.update("DELETE FROM theaters WHERE FALSE");
                    statements += 2;
                }
                return statements;
            });
            try {
                for (int i = 0; i < 20; i++) {
                    flyway.migrate();
                }
            } finally {
                done.set(true);
            }
            assertThat(other.get()).isGreaterThan(20);
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "GRANT pg_execute_server_program TO special",
                "ALTER ROLE special CREATEDB",
                "ALTER ROLE special CREATEROLE",
                "ALTER ROLE special REPLICATION",
                "ALTER ROLE special BYPASSRLS",
                "CREATE SCHEMA more AUTHORIZATION special"
            })
    void userWithRightsThatTheStartCannotTakeAwayIsRefused(String more) {
        owner.execute("CREATE ROLE special");
        try {
            var rights = new ApplicationRights(new DatabaseProperties("special", "unused"));
            owner.execute(more);

            assertThatThrownBy(() -> Flyway.configure()
                            .configuration(flyway.getConfiguration())
                            .callbacks(rights)
                            .load()
                            .migrate())
                    .hasStackTraceContaining("must not log in to the database as special");
        } finally {
            owner.execute("DROP OWNED BY special");
            owner.execute("DROP ROLE special");
        }
    }

    /** The driver takes a user in the URL and not the one from the settings. */
    @Test
    void userInsideTheUrlStopsTheStart() {
        String url = postgres.getJdbcUrl();
        String strong = url + (url.contains("?") ? "&" : "?") + "user=" + postgres.getUsername() + "&password="
                + postgres.getPassword();
        var start = new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(
                        DataSourceAutoConfiguration.class,
                        JdbcTemplateAutoConfiguration.class,
                        FlywayAutoConfiguration.class))
                .withUserConfiguration(DatabaseSettings.class)
                .withPropertyValues(
                        "DB_USER=" + postgres.getUsername(),
                        "DB_PASSWORD=" + postgres.getPassword(),
                        "DB_APP_USER=" + application.applicationUser(),
                        "DB_APP_PASSWORD=" + application.applicationPassword(),
                        "spring.datasource.hikari.maximum-pool-size=1");

        start.withPropertyValues("DB_URL=" + url)
                .run(context -> assertThat(context).hasNotFailed());
        start.withPropertyValues("DB_URL=" + strong)
                .run(context -> assertThat(context)
                        .getFailure()
                        .hasMessageContaining("as " + postgres.getUsername() + " and not as ticketledger_app")
                        .hasMessageContaining("out of DB_URL")
                        .hasMessageNotContaining("jdbc:"));
    }

    @Test
    void scriptNeedsOnlyTheRightToMakeUsers() throws Exception {
        owner.execute("CREATE ROLE maker LOGIN CREATEROLE PASSWORD 'maker'");
        try {
            for (String run : List.of("first", "again")) {
                var result = script("POSTGRES_USER=maker", "DB_APP_USER=made", "DB_APP_PASSWORD=" + run);

                assertThat(result.getExitCode()).as(result.toString()).isZero();
                assertThat(new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(), "made", run))
                                .queryForObject("SELECT current_user", String.class))
                        .isEqualTo("made");
            }
        } finally {
            owner.execute("DROP ROLE IF EXISTS made");
            owner.execute("DROP ROLE maker");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"DB_APP_USER", "DB_APP_PASSWORD"})
    void scriptRefusesAnEmptyValueAndLeavesTheOldPassword(String empty) throws Exception {
        var result = script(empty + "=");

        assertThat(result.getExitCode()).isNotZero();
        assertThat(result.getStderr()).contains("Set " + empty);
        assertThat(result.getStdout()).doesNotContain("can log in now");
        assertThatCode(() -> new DriverManagerDataSource(
                                postgres.getJdbcUrl(), application.applicationUser(), application.applicationPassword())
                        .getConnection()
                        .close())
                .doesNotThrowAnyException();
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
                .migrate();
        assertThat(limits)
                .containsOnly(
                        Map.entry("AFTER_VALIDATE", "3s 30s"),
                        Map.entry("AFTER_MIGRATE", "3s 30s"),
                        Map.entry("AFTER_MIGRATE_OPERATION_FINISH", "3s 30s"));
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

    private ExecResult script(String... environment) throws Exception {
        List<String> command = new ArrayList<>(List.of("env"));
        command.addAll(List.of(environment));
        command.add("/docker-entrypoint-initdb.d/application-user.sh");
        return postgres.execInContainer(command.toArray(String[]::new));
    }

    /** Not marked as configuration, or Spring would take it for the one of all tests here. */
    @EnableConfigurationProperties(DatabaseProperties.class)
    @Import({ApplicationRights.class, ApplicationLogin.class})
    static class DatabaseSettings {}

    /** Asks on each connection that Flyway opens: its main one, the one for callbacks, the one for migrations. */
    private record LimitsOfFlyway(Map<String, String> limits) implements Callback {

        private static final Set<Event> EVENTS =
                Set.of(Event.AFTER_VALIDATE, Event.AFTER_MIGRATE, Event.AFTER_MIGRATE_OPERATION_FINISH);

        @Override
        public boolean supports(Event event, Context context) {
            return EVENTS.contains(event);
        }

        @Override
        public boolean canHandleInTransaction(Event event, Context context) {
            return true;
        }

        @Override
        public void handle(Event event, Context context) {
            var db = new JdbcTemplate(new SingleConnectionDataSource(context.getConnection(), true));
            limits.put(
                    event.name(),
                    db.queryForObject(
                            "SELECT concat_ws(' ', current_setting('lock_timeout'),"
                                    + " current_setting('idle_in_transaction_session_timeout'))",
                            String.class));
        }

        @Override
        public String getCallbackName() {
            return "LimitsOfFlyway";
        }
    }
}
