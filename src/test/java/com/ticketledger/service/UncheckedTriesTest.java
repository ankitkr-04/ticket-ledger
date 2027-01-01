package com.ticketledger.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.CannotCreateTransactionException;

import com.ticketledger.config.UncheckedTriesProperties;

@ExtendWith(OutputCaptureExtension.class)
class UncheckedTriesTest {

    private final AtomicInteger calls = new AtomicInteger();

    @Test
    void moreThanTheLimitAreGivenUpAtOnce(CapturedOutput output) {
        var oneAtATime = new UncheckedTries(new UncheckedTriesProperties(3, Duration.ofMillis(1), 1));
        var end = new CountDownLatch(1);

        oneAtATime.takeBackLater(() -> waitFor(end));
        oneAtATime.takeBackLater(calls::incrementAndGet);

        assertThat(output).contains("still counts: too many wait for a connection");
        end.countDown();
        Awaitility.await().untilAsserted(() -> {
            oneAtATime.takeBackLater(calls::incrementAndGet);
            assertThat(calls).as("a place is free again").hasPositiveValue();
        });
    }

    @Test
    void onlyAMissingConnectionIsTriedAgain(CapturedOutput output) {
        var tries = new UncheckedTries(new UncheckedTriesProperties(5, Duration.ofMillis(1), 10));

        tries.takeBackLater(() -> {
            if (calls.incrementAndGet() < 3) {
                throw new CannotCreateTransactionException(
                        "None", new SQLTransientConnectionException("Pool is empty"));
            }
            throw new IllegalStateException("The table is gone");
        });

        Awaitility.await().untilAsserted(() -> assertThat(output).contains("The table is gone"));
        assertThat(calls).hasValue(3);
    }

    private static void waitFor(CountDownLatch end) {
        try {
            end.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
