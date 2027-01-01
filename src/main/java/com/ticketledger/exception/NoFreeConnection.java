package com.ticketledger.exception;

import java.sql.SQLTransientConnectionException;

import org.jspecify.annotations.Nullable;

/**
 * Recognises that the pool had no connection to the database in time. Hibernate, Spring's JDBC and its transactions each
 * wrap what the pool throws in an exception of their own, so only the cause tells. It looks the same if the database
 * does not answer at all.
 */
public final class NoFreeConnection {

    private NoFreeConnection() {}

    public static boolean caused(Throwable failure) {
        return find(failure) != null;
    }

    /** For jobs that go on after a failure: every further row would wait for a connection in vain. */
    public static void rethrow(RuntimeException failure) {
        if (caused(failure)) {
            throw failure;
        }
    }

    /** @return how many connections are in use and how many wait, for the log */
    public static @Nullable String stateOfPool(Throwable failure) {
        SQLTransientConnectionException found = find(failure);
        return found == null ? null : found.getMessage();
    }

    private static @Nullable SQLTransientConnectionException find(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLTransientConnectionException found) {
                return found;
            }
        }
        return null;
    }
}
