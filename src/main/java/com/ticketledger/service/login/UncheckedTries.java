package com.ticketledger.service.login;

import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;

import com.ticketledger.config.properties.UncheckedTriesProperties;
import com.ticketledger.exception.NoFreeConnection;
import com.ticketledger.service.context.LogId;

import lombok.extern.slf4j.Slf4j;

/**
 * Takes counted tries back a little later, because no connection is free now. Nobody waits for it. If the server stops
 * meanwhile, they count.
 */
@Component
@Slf4j
public class UncheckedTries {

    private final UncheckedTriesProperties properties;
    private final SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("unchecked-try-");

    public UncheckedTries(UncheckedTriesProperties properties) {
        this.properties = properties;
        executor.setVirtualThreads(true);
        executor.setConcurrencyLimit(properties.parallel());
        executor.setRejectTasksWhenLimitReached(true);
        executor.setTaskDecorator(LogId::keep);
    }

    /** @param takeBack is called again only after it found no connection, so it must not have done anything before */
    public void takeBackLater(Runnable takeBack) {
        try {
            executor.execute(() -> takeBackUntilDone(takeBack));
        } catch (TaskRejectedException e) {
            log.warn("A try that nobody checked still counts: too many wait for a connection");
        }
    }

    private void takeBackUntilDone(Runnable takeBack) {
        try {
            for (int i = 0; i < properties.attempts(); i++) {
                Thread.sleep(properties.pause());
                if (isDone(takeBack)) {
                    return;
                }
            }
            log.warn("A try that nobody checked still counts: no connection became free");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.error("A try that nobody checked still counts", e);
        }
    }

    private static boolean isDone(Runnable takeBack) {
        try {
            takeBack.run();
            return true;
        } catch (RuntimeException failure) {
            if (!NoFreeConnection.caused(failure)) {
                throw failure;
            }
            return false;
        }
    }
}
