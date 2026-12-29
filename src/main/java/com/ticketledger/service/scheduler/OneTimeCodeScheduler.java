package com.ticketledger.service.scheduler;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.ticketledger.service.OneTimeCodes;
import com.ticketledger.service.secondfactor.SecondFactors;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

/** Forgets who asked for a code, and with it the registrations that nobody has confirmed. Also apps that
 * never showed a code. */
@Component
@RequiredArgsConstructor
@Slf4j
public class OneTimeCodeScheduler {

    private final OneTimeCodes codes;
    private final SecondFactors secondFactors;

    @Scheduled(fixedDelayString = "${ticketledger.one-time-code.cleanup.interval}")
    @SchedulerLock(
            name = "OneTimeCodeScheduler_deleteOldCodes",
            lockAtLeastFor = "${ticketledger.one-time-code.cleanup.lock-at-least-for}",
            lockAtMostFor = "${ticketledger.one-time-code.cleanup.lock-at-most-for}")
    public void deleteOldCodes() {
        int deleted = codes.deleteOld();
        if (deleted > 0) {
            log.info("Deleted {} old codes", deleted);
        }
        int setups = secondFactors.deleteOldSetups();
        if (setups > 0) {
            log.info("Deleted {} authenticator apps that nobody confirmed", setups);
        }
    }
}
