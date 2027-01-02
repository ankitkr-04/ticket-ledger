package com.ticketledger.service.context;

import java.util.UUID;

import org.slf4j.MDC;

/**
 * The ID on each log line: of the request, or of the run of a job. Work that goes on in another thread has to take it
 * along with {@link #keep}.
 */
public final class LogId {

    /** Named in {@code logging.pattern.correlation} too. */
    public static final String KEY = "requestId";

    private static final String JOB_PREFIX = "job-";

    private LogId() {}

    /** @return the task, which logs in any thread with the ID that the calling thread has now */
    public static Runnable keep(Runnable task) {
        String id = MDC.get(KEY);
        return id == null ? task : () -> runWith(id, task);
    }

    /** @return the task, which gets a new ID each time it runs */
    public static Runnable newForEachRun(Runnable job) {
        return () -> runWith(JOB_PREFIX + UUID.randomUUID(), job);
    }

    private static void runWith(String id, Runnable task) {
        MDC.put(KEY, id);
        try {
            task.run();
        } finally {
            MDC.remove(KEY);
        }
    }
}
