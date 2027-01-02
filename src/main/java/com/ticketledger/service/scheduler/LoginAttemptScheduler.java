package com.ticketledger.service.scheduler;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.ticketledger.service.login.LoginLimits;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

/** Forgets who tried to log in and from where. */
@Component
@RequiredArgsConstructor
@Slf4j
public class LoginAttemptScheduler {

    private final LoginLimits loginLimits;

    @Scheduled(fixedDelayString = "${ticketledger.login.cleanup.interval}")
    @SchedulerLock(
            name = "LoginAttemptScheduler_deleteOldAttempts",
            lockAtLeastFor = "${ticketledger.login.cleanup.lock-at-least-for}",
            lockAtMostFor = "${ticketledger.login.cleanup.lock-at-most-for}")
    public void deleteOldAttempts() {
        int deleted = loginLimits.deleteOld();
        if (deleted > 0) {
            log.info("Deleted {} old counters of login attempts", deleted);
        }
    }
}
