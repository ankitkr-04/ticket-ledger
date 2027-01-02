package com.ticketledger.config;

import org.springframework.context.SmartLifecycle;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.SimpleAsyncTaskScheduler;
import org.springframework.stereotype.Component;

import com.ticketledger.service.context.LogId;

import lombok.extern.slf4j.Slf4j;

/**
 * Runs the {@code @Async} listeners. Each of them only saves a minute, because a job finds the same work in the
 * database. So a task that gets no place is dropped.
 *
 * <p>It stops with the lifecycle and not as a closed bean: that comes before any bean is closed, so the running tasks
 * still have their connections. Nor is it an {@code Executor}, because then Spring Boot would not make its own one,
 * which starts Hibernate in the background.
 */
@Component
@Slf4j
public class WorkAfterCommit implements SmartLifecycle {

    private final WorkAfterCommitProperties properties;
    private volatile SimpleAsyncTaskExecutor executor;

    public WorkAfterCommit(WorkAfterCommitProperties properties) {
        this.properties = properties;
        this.executor = newExecutor();
    }

    /** Never waits and never fails: the caller has committed. Only for methods without a result. */
    public void runOrDrop(Runnable task) {
        try {
            executor.execute(task);
        } catch (TaskRejectedException e) {
            log.warn("Work after a commit is left to its job: {}", e.getMessage());
        }
    }

    @Override
    public boolean isRunning() {
        return executor.isActive();
    }

    @Override
    public void start() {
        executor = newExecutor();
    }

    @Override
    public void stop() {
        executor.close();
    }

    /** After the requests and the jobs, which are what starts new tasks. */
    @Override
    public int getPhase() {
        return SimpleAsyncTaskScheduler.DEFAULT_PHASE - 1;
    }

    private SimpleAsyncTaskExecutor newExecutor() {
        var created = new SimpleAsyncTaskExecutor("async-vt-");
        created.setVirtualThreads(true);
        created.setConcurrencyLimit(properties.parallel());
        created.setRejectTasksWhenLimitReached(true);
        created.setTaskTerminationTimeout(properties.waitAtStop().toMillis());
        created.setTaskDecorator(LogId::keep);
        return created;
    }
}
