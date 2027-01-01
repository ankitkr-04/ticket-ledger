package com.ticketledger.service.scheduler;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.ticketledger.service.OldData;

import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

@Component
@RequiredArgsConstructor
public class OldDataScheduler {

    private final OldData oldData;

    @Scheduled(fixedDelayString = "${ticketledger.retention.interval}")
    @SchedulerLock(
            name = "OldDataScheduler_deleteOldData",
            lockAtLeastFor = "${ticketledger.retention.lock-at-least-for}",
            lockAtMostFor = "${ticketledger.retention.lock-at-most-for}")
    public void deleteOldData() {
        oldData.delete();
    }
}
