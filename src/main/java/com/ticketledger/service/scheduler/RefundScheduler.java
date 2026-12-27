package com.ticketledger.service.scheduler;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.ticketledger.config.RefundProperties;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.service.refund.RefundProcessor;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

/**
 * Finishes refunds that got no clear answer, that Stripe is still working on, or whose server stopped. A slow run can
 * outlive the job lock; the second server then finds the refunds reserved.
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
        due.forEach(refundProcessor::process);
        if (!due.isEmpty()) {
            log.info("Worked on {} refunds", due.size());
        }
    }
}
