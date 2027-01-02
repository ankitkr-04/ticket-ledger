package com.ticketledger.config.jobs;

import java.time.Instant;
import java.util.Optional;

import com.ticketledger.config.properties.JobLockProperties;
import com.ticketledger.exception.NoFreeConnection;
import com.ticketledger.service.context.LogId;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;

/**
 * Releases the lock of a job also if no connection is free when the job ends. Otherwise the lock stays until it ends by
 * itself, and all runs until then do nothing.
 */
@Slf4j
@RequiredArgsConstructor
class RetryingLockProvider implements LockProvider {

    private final LockProvider locks;
    private final JobLockProperties properties;

    @Override
    public Optional<SimpleLock> lock(LockConfiguration configuration) {
        return locks.lock(configuration).map(lock -> () -> release(lock, configuration));
    }

    private void release(SimpleLock lock, LockConfiguration configuration) {
        try {
            lock.unlock();
        } catch (RuntimeException failure) {
            if (!NoFreeConnection.caused(failure)) {
                throw failure;
            }
            // Not thrown, because it would hide why the job failed. In a thread of its own, because all jobs share one.
            // A virtual thread does not keep a server from stopping; the lock then ends by itself.
            Thread.ofVirtual()
                    .name("job-lock-" + configuration.getName())
                    .start(LogId.keep(() -> releaseLater(lock, configuration)));
        }
    }

    /**
     * ShedLock releases by the name of the job and of the computer. So a try after the end of this lock could release
     * the one of the next run.
     */
    private void releaseLater(SimpleLock lock, LockConfiguration configuration) {
        String name = configuration.getName();
        Instant lastTry = configuration.getLockAtMostUntil().minus(properties.lastTryBeforeEnd());
        try {
            while (Instant.now().plus(properties.releaseAgainAfter()).isBefore(lastTry)) {
                Thread.sleep(properties.releaseAgainAfter());
                if (isReleased(lock)) {
                    log.info("The lock of job {} was released late, because no connection was free before", name);
                    return;
                }
            }
            log.warn(
                    "The lock of job {} stays until {}, because no connection became free",
                    name,
                    configuration.getLockAtMostUntil());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.error("The lock of job {} stays until {}", name, configuration.getLockAtMostUntil(), e);
        }
    }

    private static boolean isReleased(SimpleLock lock) {
        try {
            lock.unlock();
            return true;
        } catch (RuntimeException failure) {
            if (!NoFreeConnection.caused(failure)) {
                throw failure;
            }
            return false;
        }
    }
}
