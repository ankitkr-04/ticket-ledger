package com.ticketledger.config.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import com.ticketledger.config.properties.WorkAfterCommitProperties;

/** The limits are in LogIdIntegrationTest. */
@Timeout(20)
@ExtendWith(OutputCaptureExtension.class)
class WorkAfterCommitTest {

    private final List<String> events = Collections.synchronizedList(new ArrayList<>());
    private final CountDownLatch running = new CountDownLatch(1);
    private final LoggingSystem logging = LoggingSystem.get(WorkAfterCommitTest.class.getClassLoader());

    /** Another class in the same run may have set another level. */
    @BeforeEach
    void showInformation() {
        logging.setLogLevel(WorkAfterCommit.class.getName(), LogLevel.INFO);
    }

    @AfterEach
    void levelAsBefore() {
        logging.setLogLevel(WorkAfterCommit.class.getName(), null);
    }

    /** In place of the connection pool. */
    private record Pool(List<String> events) implements AutoCloseable {
        @Override
        public void close() {
            events.add("pool closed");
        }
    }

    @Test
    void stopLetsRunningWorkEndBeforeTheConnectionsClose() throws Exception {
        var application = start(Duration.ofSeconds(10));
        var work = application.getBean(WorkAfterCommit.class);
        work.runOrDrop(() -> work(Duration.ofMillis(500)));
        running.await();

        application.close();

        assertThat(events).containsExactly("work done", "pool closed");
        work.runOrDrop(() -> events.add("never"));
        assertThat(events).as("nothing begins after the stop").hasSize(2);
    }

    @Test
    void stopDoesNotBeginWhatWaitsAndSaysSoOnce(CapturedOutput output) throws Exception {
        var application = start(Duration.ofSeconds(10));
        var work = application.getBean(WorkAfterCommit.class);
        work.runOrDrop(() -> work(Duration.ofMillis(500)));
        running.await();
        for (int i = 0; i < 5; i++) {
            work.runOrDrop(() -> events.add("began after the stop"));
        }

        application.close();

        assertThat(events).containsExactly("work done", "pool closed");
        assertThat(output.toString().lines())
                .filteredOn(line -> line.contains("left to"))
                .singleElement()
                .asString()
                .contains("5 tasks after a commit are left to their jobs");
    }

    @Test
    void stopWaitsNoLongerThanItsLimit() throws Exception {
        var application = start(Duration.ofMillis(300));
        application.getBean(WorkAfterCommit.class).runOrDrop(() -> work(Duration.ofMinutes(1)));
        running.await();
        Instant begin = Instant.now();

        application.close();

        assertThat(Duration.between(begin, Instant.now())).isBetween(Duration.ofMillis(250), Duration.ofSeconds(5));
        await().untilAsserted(() -> assertThat(events).contains("work interrupted"));
    }

    private AnnotationConfigApplicationContext start(Duration waitAtStop) {
        var application = new AnnotationConfigApplicationContext();
        application.registerBean(
                WorkAfterCommitProperties.class, () -> new WorkAfterCommitProperties(1, 5, waitAtStop));
        application.registerBean(WorkAfterCommit.class);
        // Made last, so as a bean it is closed first.
        application.registerBean(Pool.class, () -> new Pool(events));
        application.refresh();
        return application;
    }

    private void work(Duration time) {
        running.countDown();
        try {
            Thread.sleep(time);
            events.add("work done");
        } catch (InterruptedException e) {
            events.add("work interrupted");
            Thread.currentThread().interrupt();
        }
    }
}
