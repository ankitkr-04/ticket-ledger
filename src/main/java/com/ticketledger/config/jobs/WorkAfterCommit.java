package com.ticketledger.config.jobs;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.concurrent.SimpleAsyncTaskScheduler;
import org.springframework.stereotype.Component;

import com.ticketledger.config.properties.WorkAfterCommitProperties;
import com.ticketledger.service.context.LogId;

import lombok.extern.slf4j.Slf4j;

/**
 * Runs the {@code @Async} listeners, some at the same time and the others in turn. A task that waits holds nothing in
 * the database, where a job finds the same work. So it does no harm if one is dropped or the server stops.
 *
 * <p>It stops with the lifecycle and not as a closed bean: that comes before any bean is closed, so the running tasks
 * still have their connections. Nor is it an {@code Executor}, because then Spring Boot would not make its own one,
 * which starts Hibernate in the background.
 */
@Component
@Slf4j
public class WorkAfterCommit implements SmartLifecycle {

    private final WorkAfterCommitProperties properties;
    private volatile ThreadPoolExecutor executor;

    public WorkAfterCommit(WorkAfterCommitProperties properties) {
        this.properties = properties;
        this.executor = newExecutor();
    }

    /** Never waits and never fails: the caller has committed. Only for methods without a result. */
    public void runOrDrop(Runnable task) {
        try {
            executor.execute(LogId.keep(task));
        } catch (RejectedExecutionException e) {
            log.warn(
                    "Work after a commit is left to its job: {} tasks run and {} wait",
                    executor.getActiveCount(),
                    executor.getQueue().size());
        }
    }

    @Override
    public boolean isRunning() {
        return !executor.isShutdown();
    }

    @Override
    public void start() {
        executor = newExecutor();
    }

    /** Tasks that run may end, those that wait do not begin. */
    @Override
    public void stop() {
        executor.shutdown();
        List<Runnable> left = new ArrayList<>();
        executor.getQueue().drainTo(left);
        if (!left.isEmpty()) {
            log.info("{} tasks after a commit are left to their jobs, because the application stops", left.size());
        }
        try {
            if (!executor.awaitTermination(properties.waitAtStop().toMillis(), TimeUnit.MILLISECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /** After the requests and the jobs, which are what starts new tasks. */
    @Override
    public int getPhase() {
        return SimpleAsyncTaskScheduler.DEFAULT_PHASE - 1;
    }

    private ThreadPoolExecutor newExecutor() {
        return new ThreadPoolExecutor(
                properties.parallel(),
                properties.parallel(),
                0,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(properties.waiting()),
                Thread.ofVirtual().name("async-vt-", 0).factory());
    }
}
