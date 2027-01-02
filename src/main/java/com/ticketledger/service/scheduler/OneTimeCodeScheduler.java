package com.ticketledger.service.scheduler;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.ticketledger.service.google.GoogleLogins;
import com.ticketledger.service.login.OneTimeCodes;
import com.ticketledger.service.secondfactor.SecondFactors;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

/** Forgets who asked for a code, and with it the registrations that nobody has confirmed. Also apps that
 * never showed a code, and logins with Google that nobody finished. */
@Component
@RequiredArgsConstructor
@Slf4j
public class OneTimeCodeScheduler {

    private final OneTimeCodes codes;
    private final SecondFactors secondFactors;
    private final GoogleLogins googleLogins;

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
        int nonces = googleLogins.deleteOldNonces();
        if (nonces > 0) {
            log.info("Deleted {} logins with Google that nobody finished", nonces);
        }
        int setups = secondFactors.deleteOldSetups();
        if (setups > 0) {
            log.info("Deleted {} authenticator apps that nobody confirmed", setups);
        }
    }
}
