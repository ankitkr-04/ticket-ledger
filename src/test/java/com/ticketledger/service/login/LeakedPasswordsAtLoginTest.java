package com.ticketledger.service.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.config.properties.LeakedPasswordsAtLoginProperties;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.service.login.LeakedPasswords.Finding;

/** The way through the database is in LeakedPasswordsAtLoginIntegrationTest. */
@ExtendWith(OutputCaptureExtension.class)
class LeakedPasswordsAtLoginTest {

    private static final String PASSWORD = "never print this password";

    private final LeakedPasswords leakedPasswords = mock();
    private final UserRepository userRepository = mock();

    @ParameterizedTest
    @CsvSource({"false, true", "true, false"})
    void eachOfTheTwoSwitchesIsEnough(boolean atLogin, boolean atAll) {
        when(leakedPasswords.isEnabled()).thenReturn(atAll);

        check(atLogin).look(UUID.randomUUID(), "hash", PASSWORD);

        await().during(Duration.ofMillis(200)).untilAsserted(() -> verifyNoInteractions(userRepository));
    }

    /** A login has long been answered then. But nothing of the password may be in the log. */
    @Test
    void failureIsNamedWithoutThePassword(CapturedOutput output) {
        when(leakedPasswords.isEnabled()).thenReturn(true);
        when(userRepository.beginPasswordCheck(any(), any(), any(), any())).thenReturn(1);
        when(leakedPasswords.look(PASSWORD)).thenThrow(new IllegalStateException("broken: " + PASSWORD));

        check(true).look(UUID.randomUUID(), "hash", PASSWORD);

        await().until(() -> output.toString().contains("IllegalStateException"));
        assertThat(output).doesNotContain(PASSWORD);
    }

    @Test
    @Timeout(5)
    void loginDoesNotWaitAlsoIfAllPlacesAreTaken(CapturedOutput output) {
        var answer = new CountDownLatch(1);
        when(leakedPasswords.isEnabled()).thenReturn(true);
        when(userRepository.beginPasswordCheck(any(), any(), any(), any())).thenReturn(1);
        when(leakedPasswords.look(PASSWORD)).thenAnswer(call -> {
            answer.await();
            return Finding.UNKNOWN;
        });
        var check = check(true);

        for (int i = 0; i < 21; i++) {
            check.look(UUID.randomUUID(), "hash", PASSWORD);
        }

        assertThat(output).contains("Too many passwords are looked up right now");
        answer.countDown();
    }

    private LeakedPasswordsAtLogin check(boolean enabled) {
        return new LeakedPasswordsAtLogin(
                leakedPasswords,
                new LeakedPasswordsAtLoginProperties(enabled, Duration.ofDays(30), 20),
                userRepository,
                mock(),
                mock(),
                new TransactionTemplate(mock(PlatformTransactionManager.class)));
    }
}
