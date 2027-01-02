package com.ticketledger.integration.technical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import com.ticketledger.config.jobs.AsyncConfig;
import com.ticketledger.config.jobs.WorkAfterCommit;
import com.ticketledger.config.properties.WorkAfterCommitProperties;
import com.ticketledger.exception.AsyncExceptionHandler;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

@SpringJUnitConfig(classes = {AsyncFailureIntegrationTest.AsyncTestConfig.class})
class AsyncFailureIntegrationTest {

    @Autowired
    private FailingService failingService;

    @Autowired
    private MeterRegistry meterRegistry;

    @Test
    void shouldTrapAsyncExceptionAndRecordMetric() {
        failingService.throwErrorInBackground();
        await().atMost(2, TimeUnit.SECONDS).untilAsserted(() -> {
            double failureCount = meterRegistry
                    .counter(
                            "async.execution.failure",
                            "method",
                            "throwErrorInBackground",
                            "exception",
                            "RuntimeException")
                    .count();

            assertThat(failureCount).isEqualTo(1.0);
        });
    }

    @Configuration
    @Import({AsyncConfig.class, WorkAfterCommit.class, AsyncExceptionHandler.class})
    static class AsyncTestConfig {
        @Bean
        public MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }

        @Bean
        public WorkAfterCommitProperties workAfterCommitProperties() {
            return new WorkAfterCommitProperties(1, 1, Duration.ofSeconds(1));
        }

        @Bean
        public FailingService failingService() {
            return new FailingService();
        }
    }

    @Service
    static class FailingService {
        @Async
        public void throwErrorInBackground() {
            throw new RuntimeException("I am a simulated failure!");
        }
    }
}
