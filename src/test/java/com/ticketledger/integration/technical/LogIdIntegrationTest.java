package com.ticketledger.integration.technical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.config.jobs.WorkAfterCommit;
import com.ticketledger.config.properties.WorkAfterCommitProperties;
import com.ticketledger.service.scheduler.MailScheduler;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.LogLines;
import com.ticketledger.support.LogLines.Line;
import com.ticketledger.support.Logins;

import tools.jackson.databind.JsonNode;

/** Somebody who has one ID finds all lines of that request or job, and no others. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class LogIdIntegrationTest {

    private static final String PASSWORD = "Secure Pass 12345";

    @Autowired
    private RestTestClient client;

    @Autowired
    private Logins logins;

    @Autowired
    private MailScheduler mailScheduler;

    @Autowired
    private TaskScheduler taskScheduler;

    @Autowired
    private WorkAfterCommit workAfterCommit;

    @Autowired
    private WorkAfterCommitProperties limit;

    @Autowired
    private JdbcTemplate jdbc;

    /** Never used twice, because the mailbox keeps the mails of all tests. */
    private final String anna = "anna-" + UUID.randomUUID() + "@cinema.test";

    private LogLines log;

    @BeforeEach
    void openLog() {
        log = new LogLines();
    }

    @AfterEach
    void closeLog() {
        log.close();
    }

    @Test
    void requestAndItsMailInTheBackgroundHaveTheIdOfTheHeader() {
        String first = idOf(register(anna));
        awaitMails("SENT", 1);
        String second = idOf(register("other-" + anna));
        awaitMails("SENT", 2);

        assertThat(first).isNotBlank().isNotEqualTo(second);
        assertThat(log.withId(first)).extracting(Line::text).anyMatch(text -> text.contains("registrations"));
        assertThat(log.ofThreads("async-vt-"))
                .isNotEmpty()
                .extracting(Line::id)
                .containsOnly(first, second)
                .as("first all lines of one, then all of the other")
                .isSortedAccordingTo((one, other) -> Boolean.compare(one.equals(second), other.equals(second)));
    }

    @Test
    void lookForALeakedPasswordHasTheIdOfTheLogin() {
        logins.register(anna, PASSWORD, null);

        String id = idOf(post("login", Map.of("email", anna, "password", PASSWORD)));

        await().untilAsserted(
                        () -> assertThat(log.ofThreads("leaked-password-")).isNotEmpty());
        assertThat(log.ofThreads("leaked-password-")).extracting(Line::id).containsOnly(id);
    }

    @Test
    void headerErrorAndPrintedLineNameTheSameIdAndNeverOneFromOutside(CapturedOutput output) {
        var answer = client.post()
                .uri("/api/v1/auth/login")
                .header("X-Request-ID", "from-outside")
                .body(Map.of("email", "nobody@example.com", "password", "wrong-password"))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(JsonNode.class)
                .returnResult();

        String id = idOf(answer);
        assertThat(answer.getResponseBody().path("requestId").asString()).isEqualTo(id);
        assertThat(log.withId(id)).isNotEmpty();
        assertThat(log.withId("from-outside")).isEmpty();
        assertThat(output.toString().lines())
                .anyMatch(line -> line.contains("[" + id + " ") && line.contains("refused with LOGIN_FAILED"));
    }

    @Test
    void eachRunOfAJobHasAnIdOfItsOwnAlsoForItsLock() {
        var runs = new CountDownLatch(2);

        var job = taskScheduler.scheduleWithFixedDelay(
                () -> {
                    mailScheduler.sendDueMails();
                    runs.countDown();
                },
                Duration.ofMillis(50));
        await().until(() -> runs.getCount() == 0);
        job.cancel(false);

        List<Line> locks = log.ofThreads("scheduling-").stream()
                .filter(line -> line.text().contains("shedlock"))
                .toList();
        assertThat(locks).hasSizeGreaterThanOrEqualTo(4);
        assertThat(log.ofThreads("scheduling-")).extracting(Line::id).allMatch(id -> id.startsWith("job-"));
        String firstRun = locks.getFirst().id();
        assertThat(log.withId(firstRun))
                .as("taken, looked for mails, released")
                .extracting(Line::text)
                .anyMatch(text -> text.contains("mails"))
                .filteredOn(text -> text.contains("shedlock"))
                .hasSizeGreaterThanOrEqualTo(2);
        assertThat(locks).extracting(Line::id).anyMatch(id -> !id.equals(firstRun));
    }

    @Test
    void withAllPlacesTakenTheMailWaitsForOneAndNeedsNoJob() {
        var end = new CountDownLatch(1);
        IntStream.range(0, limit.parallel()).forEach(i -> workAfterCommit.runOrDrop(() -> waitFor(end)));
        String id;
        try {
            var answer = register(anna);
            id = idOf(answer);

            assertThat(answer.getStatus().is2xxSuccessful()).isTrue();
            await().during(Duration.ofMillis(300)).untilAsserted(() -> awaitMails("WAITING", 1));
        } finally {
            end.countDown();
        }

        awaitMails("SENT", 1);
        assertThat(log.ofThreads("async-vt-")).isNotEmpty().extracting(Line::id).containsOnly(id);
    }

    @Test
    void withTheLineFullTooTheRequestAnswersAndTheJobSendsTheMail(CapturedOutput output) {
        var end = new CountDownLatch(1);
        IntStream.range(0, limit.parallel() + limit.waiting())
                .forEach(i -> workAfterCommit.runOrDrop(() -> waitFor(end)));
        try {
            var answer = register(anna);

            assertThat(answer.getStatus().is2xxSuccessful()).isTrue();
            assertThat(output.toString().lines())
                    .filteredOn(line -> line.contains("Work after a commit is left to its job"))
                    .singleElement()
                    .asString()
                    .contains(idOf(answer))
                    .contains("WARN");
            awaitMails("WAITING", 1);

            mailScheduler.sendDueMails();

            awaitMails("SENT", 1);
        } finally {
            end.countDown();
        }
    }

    private EntityExchangeResult<JsonNode> register(String email) {
        return post("register", Map.of("email", email, "password", PASSWORD));
    }

    private EntityExchangeResult<JsonNode> post(String action, Map<String, ?> body) {
        return client.post()
                .uri("/api/v1/auth/" + action)
                .body(body)
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
    }

    private static String idOf(EntityExchangeResult<?> answer) {
        return answer.getResponseHeaders().getFirst("X-Request-ID");
    }

    private void awaitMails(String status, int count) {
        await().untilAsserted(() -> assertThat(
                        jdbc.queryForObject("SELECT count(*) FROM mails WHERE status::text = ?", Integer.class, status))
                .isEqualTo(count));
    }

    private static void waitFor(CountDownLatch end) {
        try {
            end.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
