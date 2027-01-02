package com.ticketledger.integration.rights;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.config.properties.OwnerProperties;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.service.login.LeakedPasswords;
import com.ticketledger.service.rights.FirstOwner;
import com.ticketledger.service.rights.SecurityEvents;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** Runs again what the application does at its start, each time with other values. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class FirstOwnerIntegrationTest {

    private static final String EMAIL = "boss@example.com";
    private static final String PASSWORD = "Secure Pass 12345";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private Validator validator;

    @Autowired
    private LeakedPasswords leakedPasswords;

    @Autowired
    private Logins logins;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private SecurityEvents securityEvents;

    @Test
    void createsAnOwnerWhoCanLogIn(CapturedOutput output) {
        start("Boss@Example.com", PASSWORD);

        var api = new ApiCalls(client);
        var login = api.post(null, "/api/v1/auth/login", Map.of("email", EMAIL, "password", PASSWORD));
        assertThat(login.status()).isEqualTo(200);
        logins.showSecondFactor(EMAIL);
        assertThat(api.get(login.body().path("accessToken").asString(), "/api/v1/owner/admins")
                        .status())
                .isEqualTo(200);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM security_events e JOIN users u ON u.id = e.subject_id"
                                + " WHERE e.kind = 'OWNER_CREATED' AND u.role = 'OWNER' AND e.actor_id IS NULL",
                        Integer.class))
                .isEqualTo(1);
        assertThat(output).doesNotContain(PASSWORD).doesNotContain(EMAIL);
    }

    @Test
    void twoServersThatStartTogetherCreateOneOwner() throws Exception {
        // Both have looked for an owner and found none before one of them goes on.
        var bothHaveLooked = new CyclicBarrier(2);
        PasswordEncoder slow = new PasswordEncoder() {
            @Override
            public String encode(CharSequence password) {
                try {
                    bothHaveLooked.await(10, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return "unused";
            }

            @Override
            public boolean matches(CharSequence password, String hash) {
                return false;
            }
        };

        for (int round = 0; round < 5; round++) {
            jdbc.update("DELETE FROM security_events");
            jdbc.update("DELETE FROM users WHERE role = 'OWNER'");
            List<Future<?>> starts = new ArrayList<>();
            try (var pool = Executors.newFixedThreadPool(2)) {
                starts.add(pool.submit(() -> start("one@example.com", PASSWORD, slow)));
                starts.add(pool.submit(() -> start("two@example.com", PASSWORD, slow)));
            }
            for (Future<?> start : starts) {
                start.get();
            }

            assertThat(owners()).isEqualTo(1);
        }
    }

    @Test
    void accountOfAStrangerWithThisEmailIsNotPromoted(CapturedOutput output) {
        jdbc.update("INSERT INTO users (email, password_hash) VALUES (?, 'of a stranger')", EMAIL);

        start("BOSS@example.com", PASSWORD);

        assertThat(owners()).isZero();
        assertThat(jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, EMAIL))
                .isEqualTo("of a stranger");
        assertThat(output).contains("ERROR").contains("OWNER_EMAIL already belongs to an account");
    }

    @ParameterizedTest
    @CsvSource({
        "boss@example.com, Too short 1234, between 15 and 128",
        "boss@example.com, a leaked password, leaked",
        "not an email, Secure Pass 12345, Invalid email"
    })
    void valuesThatNobodyElseMayUseStopTheStart(String email, String password, String reason) {
        assertThatThrownBy(() -> start(email, password))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(reason)
                .hasMessageNotContaining(password);

        assertThat(owners()).isZero();
    }

    @ParameterizedTest
    @CsvSource({"'', ''", "boss@example.com, ''", "'', Secure Pass 12345"})
    void startsWithAWarningIfAValueIsMissing(String email, String password, CapturedOutput output) {
        start(email, password);

        assertThat(owners()).isZero();
        assertThat(output).contains("WARN").contains("There is no owner");
    }

    @Test
    void valuesAreIgnoredWhileThereIsAnActiveOwner() {
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES ('first@example.com', 'unused', 'OWNER')");

        start(EMAIL, "weak");

        assertThat(owners()).isEqualTo(1);
    }

    @Test
    void disabledOwnerDoesNotCount() {
        jdbc.update("INSERT INTO users (email, password_hash, role, disabled_at)"
                + " VALUES ('first@example.com', 'unused', 'OWNER', now())");

        start(EMAIL, PASSWORD);

        assertThat(owners()).isEqualTo(1);
    }

    @Test
    void emailOfTheFirstOwnerCountsAsConfirmed() {
        start(EMAIL, PASSWORD);

        assertThat(jdbc.queryForObject(
                        "SELECT email_verified_at IS NOT NULL FROM users WHERE email = ?", Boolean.class, EMAIL))
                .isTrue();
    }

    private void start(String email, String password) {
        start(email, password, passwordEncoder);
    }

    private void start(String email, String password, PasswordEncoder encoder) {
        new FirstOwner(
                        new OwnerProperties(email, password, Duration.ofDays(7)),
                        userRepository,
                        validator,
                        leakedPasswords,
                        encoder,
                        transactionTemplate,
                        securityEvents)
                .run(new DefaultApplicationArguments());
    }

    private int owners() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM users WHERE role = 'OWNER' AND disabled_at IS NULL", Integer.class);
    }
}
