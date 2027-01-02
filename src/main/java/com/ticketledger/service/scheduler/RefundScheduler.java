package com.ticketledger.service.scheduler;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.ticketledger.config.properties.RefundProperties;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.service.refund.RefundProcessor;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

/**
 * Finishes refunds that got no clear answer, that Stripe is still working on, or whose server stopped. Then it asks
 * once more about older ones that were paid.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RefundScheduler {

    private final RefundRepository refundRepository;
    private final RefundProcessor refundProcessor;
    private final RefundProperties properties;

    @Scheduled(fixedDelayString = "${ticketledger.refund.interval}")
    @SchedulerLock(
            name = "RefundScheduler_processDueRefunds",
            lockAtLeastFor = "${ticketledger.refund.lock-at-least-for}",
            lockAtMostFor = "${ticketledger.refund.lock-at-most-for}")
    public void processDueRefunds() {
        List<UUID> due = refundRepository.findDue(Instant.now(), Limit.of(properties.batchSize()));
        Instant stopAt = Instant.now().plus(properties.timeBudget());
        int processed = 0;
        for (UUID refundId : due) {
            if (!Instant.now().isBefore(stopAt)) {
                log.warn("Stripe is slow: {} due refunds wait for the next run", due.size() - processed);
                break;
            }
            refundProcessor.process(refundId);
            processed++;
        }
        if (processed > 0) {
            log.info("Worked on {} refunds", processed);
        }
        if (processed == due.size() && due.size() < properties.batchSize()) {
            lookAgainUntil(stopAt);
        }
    }

    /** Only in the time that is left: whoever still waits for the money comes first. */
    private void lookAgainUntil(Instant stopAt) {
        for (UUID refundId : refundRepository.findToLookAgain(Instant.now(), Limit.of(properties.batchSize()))) {
            if (!Instant.now().isBefore(stopAt)) {
                return;
            }
            refundProcessor.lookAgain(refundId);
        }
    }
}
