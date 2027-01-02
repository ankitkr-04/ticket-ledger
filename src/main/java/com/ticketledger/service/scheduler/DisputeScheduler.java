package com.ticketledger.service.scheduler;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.ticketledger.config.properties.DisputeProperties;
import com.ticketledger.domain.enums.DisputeStatus;
import com.ticketledger.domain.repository.DisputeRepository;
import com.ticketledger.exception.NoFreeConnection;
import com.ticketledger.service.dispute.DisputeEventHandler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

/** Reminds the owner of disputes that nobody has answered. */
@Component
@RequiredArgsConstructor
@Slf4j
public class DisputeScheduler {

    /** What is left waits for the next run. */
    private static final Limit BATCH = Limit.of(50);

    private static final List<DisputeStatus> WAITING =
            Stream.of(DisputeStatus.values()).filter(DisputeStatus::waitsForUs).toList();

    private final DisputeRepository disputeRepository;
    private final DisputeEventHandler disputeEventHandler;
    private final DisputeProperties properties;

    @Scheduled(fixedDelayString = "${ticketledger.dispute.interval}")
    @SchedulerLock(
            name = "DisputeScheduler_remind",
            lockAtLeastFor = "${ticketledger.dispute.lock-at-least-for}",
            lockAtMostFor = "${ticketledger.dispute.lock-at-most-for}")
    public void remind() {
        Instant now = Instant.now();
        Instant before = now.plus(properties.remindBefore());
        for (UUID id : disputeRepository.findToRemind(WAITING, now, before, BATCH)) {
            try {
                disputeEventHandler.remind(id, before);
            } catch (RuntimeException e) {
                NoFreeConnection.rethrow(e);
                log.error("The reminder of dispute {} was not saved, the next run tries again", id, e);
            }
        }
    }
}
