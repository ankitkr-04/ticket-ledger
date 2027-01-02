package com.ticketledger.integration.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import javax.sql.DataSource;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.BadCredentialsException;

import com.ticketledger.exception.NoFreeConnection;
import com.ticketledger.service.login.LoginLimits;
import com.ticketledger.support.IntegrationTest;
import com.zaxxer.hikari.HikariDataSource;

/** What happens to a counted try if no connection to the database is free while it is checked, or just after. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class UncheckedTriesIntegrationTest {

    private static final String EMAIL = "anna@example.com";
    private static final String ADDRESS = "192.0.2.7";
    private static final UUID USER = UUID.fromString("01937b5c-b111-7000-8000-00000000000a");

    @Autowired
    private LoginLimits limits;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    private final List<Connection> taken = new ArrayList<>();

    private enum Kind {
        PASSWORD,
        CODE,
        GOOGLE,
        SECOND_FACTOR
    }

    @BeforeEach
    void waitOnlyShortlyForAConnection() {
        pool().setConnectionTimeout(300);
    }

    @AfterEach
    void giveConnectionsBack() {
        pool().setConnectionTimeout(5_000);
        free();
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void tryThatNobodyCheckedDoesNotCountAndTheNextWrongOnesDo(Kind kind) throws Exception {
        wrongTries(kind, 4);

        Throwable failure = catchThrowable(() -> guard(kind, () -> {
            takeAll();
            return Optional.of(readDatabase());
        }));
        free();

        assertThat(failure).matches(NoFreeConnection::caused);
        awaitAttempts(kind, 4);
        Thread.sleep(300);
        assertThat(attempts(kind)).as("taken back once").containsOnly(4);
        wrongTries(kind, 1);
        assertThat(attempts(kind)).containsOnly(5);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void rightOneIsAnsweredAndDoesNotCountEither(Kind kind) {
        wrongTries(kind, 4);

        String answer = guard(kind, () -> {
            takeAll();
            return Optional.of("right");
        });
        free();

        assertThat(answer).isEqualTo("right");
        awaitAttempts(kind, 4);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void withAConnectionAgainItIsTakenBackBeforeTheAnswer(Kind kind) {
        wrongTries(kind, 2);

        Throwable failure = catchThrowable(() -> guard(kind, () -> {
            takeAll();
            try {
                return Optional.of(readDatabase());
            } finally {
                free();
            }
        }));

        assertThat(failure).matches(NoFreeConnection::caused);
        assertThat(attempts(kind)).containsOnly(2);
    }

    @Test
    void countingThatBeganMeanwhileLosesNoTry() throws Exception {
        assertThatThrownBy(() -> guard(Kind.CODE, () -> {
            takeAll();
            return Optional.of(readDatabase());
        }));
        change("UPDATE login_attempts SET attempts = 3, window_started_at = window_started_at + interval '15 minutes'");
        free();

        Thread.sleep(1_000);

        assertThat(attempts(Kind.CODE)).containsOnly(3);
    }

    @Test
    void pauseThatOthersCausedMeanwhileStays() throws Exception {
        wrongTries(Kind.SECOND_FACTOR, 1);
        assertThatThrownBy(() -> guard(Kind.SECOND_FACTOR, () -> {
            takeAll();
            return Optional.of(readDatabase());
        }));
        change("UPDATE login_attempts SET attempts = 6, blocked_until = now() + interval '2 minutes'");
        free();

        awaitAttempts(Kind.SECOND_FACTOR, 5);

        assertThat(jdbc.queryForObject("SELECT blocked_until > now() FROM login_attempts", Boolean.class))
                .isTrue();
    }

    @Test
    void withoutAConnectionForLongItIsGivenUpWithOneLineThatNamesNobody(CapturedOutput output) throws Exception {
        String line = "A try that nobody checked still counts";
        assertThatThrownBy(() -> guard(Kind.PASSWORD, () -> {
            takeAll();
            return Optional.of(readDatabase());
        }));

        Awaitility.await().untilAsserted(() -> assertThat(output).contains(line));
        free();
        Thread.sleep(300);

        assertThat(attempts(Kind.PASSWORD)).containsOnly(1);
        assertThat(output.getOut().split(line, -1)).hasSize(2);
        assertThat(output).doesNotContain(EMAIL, ADDRESS);
    }

    private <T> T guard(Kind kind, Supplier<Optional<T>> check) {
        return switch (kind) {
            case PASSWORD ->
                limits.guard(EMAIL, ADDRESS, () -> check.get().orElseThrow(() -> new BadCredentialsException("Wrong")));
            case CODE -> limits.guardCode(ADDRESS, check);
            case GOOGLE -> limits.guardGoogleToken(ADDRESS, check);
            case SECOND_FACTOR -> limits.guardSecondFactor(USER, check);
        };
    }

    private void wrongTries(Kind kind, int count) {
        for (int i = 0; i < count; i++) {
            assertThatThrownBy(() -> guard(kind, Optional::empty))
                    .isNotNull()
                    .matches(failure -> !NoFreeConnection.caused(failure));
        }
    }

    private String readDatabase() {
        return jdbc.queryForObject("SELECT 'a check'", String.class);
    }

    private void awaitAttempts(Kind kind, int count) {
        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(attempts(kind)).containsOnly(count));
    }

    /** Of each counter. A password has three. */
    private List<Integer> attempts(Kind kind) {
        List<Integer> attempts = jdbc.queryForList("SELECT attempts FROM login_attempts", Integer.class);
        assertThat(attempts).hasSize(kind == Kind.PASSWORD ? 3 : 1);
        return attempts;
    }

    /** Over one of the connections that the test has taken. */
    private void change(String sql) throws SQLException {
        try (var statement = taken.getFirst().createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    private void takeAll() {
        try {
            for (int i = 0; i < pool().getMaximumPoolSize(); i++) {
                taken.add(dataSource.getConnection());
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private void free() {
        for (Connection connection : taken) {
            try {
                connection.close();
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }
        taken.clear();
    }

    private HikariDataSource pool() {
        return (HikariDataSource) dataSource;
    }
}
