package com.ticketledger.config.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.IntFunction;

import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.transaction.CannotCreateTransactionException;

import com.ticketledger.config.properties.JobLockProperties;
import com.ticketledger.service.context.LogId;

import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;

class RetryingLockProviderTest {

    private static final Duration LOCK = Duration.ofMillis(600);
    private static final Duration DISTANCE = Duration.ofMillis(200);
    private static final RuntimeException NO_CONNECTION = new CannotCreateTransactionException(
            "No transaction", new SQLTransientConnectionException("Pool is empty"));

    private final List<Instant> tries = Collections.synchronizedList(new ArrayList<>());

    @Test
    void lockIsReleasedAsSoonAsAConnectionIsFreeAndNeverAgain() throws Exception {
        Instant end = runJob(number -> number < 4 ? NO_CONNECTION : null, () -> {});

        Awaitility.await().untilAsserted(() -> assertThat(tries).hasSize(4));
        sleepUntil(end);
        assertThat(tries).hasSize(4);
    }

    @Test
    void noTryBeginsShortlyBeforeTheEndOfTheLockOrLater() throws Exception {
        Instant end = runJob(number -> NO_CONNECTION, () -> {});
        assertThat(Instant.now()).as("the other jobs need not wait").isBefore(end.minus(DISTANCE));

        sleepUntil(end.plusMillis(200));

        assertThat(tries)
                .hasSizeGreaterThan(3)
                .allSatisfy(time -> assertThat(time).isBefore(end.minus(DISTANCE.dividedBy(2))));
    }

    @Test
    void lateReleaseKeepsTheIdOfTheJob() {
        List<String> ids = Collections.synchronizedList(new ArrayList<>());

        LogId.newForEachRun(() -> runJob(
                        number -> {
                            ids.add(MDC.get(LogId.KEY));
                            return number < 2 ? NO_CONNECTION : null;
                        },
                        () -> {}))
                .run();

        Awaitility.await().untilAsserted(() -> assertThat(ids).hasSize(2));
        assertThat(ids.getFirst()).startsWith("job-").isEqualTo(ids.getLast());
    }

    @Test
    void failureOfTheJobIsTheOneThatIsSeen() {
        var own = new IllegalStateException("The job");

        assertThatThrownBy(() -> runJob(number -> NO_CONNECTION, () -> {
                    throw own;
                }))
                .isSameAs(own);
    }

    @Test
    void anyOtherFailureIsThrownAndNotTriedAgain() throws Exception {
        var other = new IllegalStateException("The table is gone");

        assertThatThrownBy(() -> runJob(number -> other, () -> {})).isSameAs(other);

        Thread.sleep(100);
        assertThat(tries).hasSize(1);
    }

    @Test
    void anotherFailureEndsTheTries() throws Exception {
        Instant end = runJob(number -> number < 3 ? NO_CONNECTION : new IllegalStateException("Closed"), () -> {});

        sleepUntil(end);

        assertThat(tries).hasSize(3);
    }

    /** @return when the lock ends by itself */
    private Instant runJob(IntFunction<@Nullable RuntimeException> release, Runnable job) {
        LockProvider database = configuration -> Optional.of(() -> {
            tries.add(Instant.now());
            RuntimeException failure = release.apply(tries.size());
            if (failure != null) {
                throw failure;
            }
        });
        var locks = new RetryingLockProvider(database, new JobLockProperties(Duration.ofMillis(20), DISTANCE));
        var configuration = new LockConfiguration(Instant.now(), "job", LOCK, Duration.ZERO);
        new DefaultLockingTaskExecutor(locks).executeWithLock(job, configuration);
        return configuration.getLockAtMostUntil();
    }

    private static void sleepUntil(Instant time) throws InterruptedException {
        Thread.sleep(Duration.between(Instant.now(), time));
    }
}
