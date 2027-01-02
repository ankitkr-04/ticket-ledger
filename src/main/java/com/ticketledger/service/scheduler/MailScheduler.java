package com.ticketledger.service.scheduler;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.ticketledger.config.properties.MailDeliveryProperties;
import com.ticketledger.domain.repository.MailRepository;
import com.ticketledger.service.mail.DeliveryResult.NoServer;
import com.ticketledger.service.mail.MailOutbox;
import com.ticketledger.service.mail.MailProcessor;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

/** Sends mails that could not be sent at once, or whose server stopped. Forgets the old ones. */
@Component
@RequiredArgsConstructor
@Slf4j
public class MailScheduler {

    private final MailRepository mailRepository;
    private final MailProcessor mailProcessor;
    private final MailOutbox outbox;
    private final MailDeliveryProperties properties;

    @Scheduled(fixedDelayString = "${ticketledger.mail.interval}")
    @SchedulerLock(
            name = "MailScheduler_sendDueMails",
            lockAtLeastFor = "${ticketledger.mail.lock-at-least-for}",
            lockAtMostFor = "${ticketledger.mail.lock-at-most-for}")
    public void sendDueMails() {
        List<UUID> due =
                mailRepository.findDue(Instant.now(), MailOutbox.BEFORE_OTHERS, Limit.of(properties.batchSize()));
        Instant stopAt = Instant.now().plus(properties.timeBudget());
        int processed = 0;
        for (UUID mailId : due) {
            if (!Instant.now().isBefore(stopAt)) {
                log.warn("The mail server is slow: {} due mails wait for the next run", due.size() - processed);
                break;
            }
            if (mailProcessor.process(mailId).orElse(null) instanceof NoServer(String reason)) {
                log.warn("{} due mails wait for a later run: {}", due.size() - processed, reason);
                break;
            }
            processed++;
        }
        if (processed > 0) {
            log.info("Worked on {} mails", processed);
        }
    }

    @Scheduled(fixedDelayString = "${ticketledger.mail.cleanup.interval}")
    @SchedulerLock(
            name = "MailScheduler_deleteOldMails",
            lockAtLeastFor = "${ticketledger.mail.cleanup.lock-at-least-for}",
            lockAtMostFor = "${ticketledger.mail.cleanup.lock-at-most-for}")
    public void deleteOldMails() {
        int deleted = outbox.deleteOld();
        if (deleted > 0) {
            log.info("Deleted {} old mails", deleted);
        }
    }
}
