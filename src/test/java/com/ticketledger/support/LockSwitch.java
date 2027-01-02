package com.ticketledger.support;

import java.lang.StackWalker.StackFrame;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * Takes the locks of one place in the program out of the SQL that Hibernate sends, or makes them weaker. Off in all
 * normal tests: only {@link LockSwitchRun} turns it on. SQL that does not go through Hibernate is not reached.
 */
final class LockSwitch {

    enum Strength {
        GONE,
        WEAKER
    }

    /**
     * @param method that asks the repository, for example "CheckInService.checkIn"
     * @param sqlPart only statements with this text, if the method takes several locks
     */
    record Place(String method, String sqlPart) {}

    private record Change(Place place, Strength strength, AtomicInteger count) {}

    private static final Pattern ROW =
            Pattern.compile("\\s+for (no key update|update|share)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ADVISORY = Pattern.compile("pg_advisory_xact_lock(_shared)?\\((?:1, )?");

    private static volatile Change change;

    private LockSwitch() {}

    static void turnOn(Place place, Strength strength) {
        change = new Change(place, strength, new AtomicInteger());
    }

    /** @return how many statements were changed */
    static int turnOff() {
        int count = change.count().get();
        change = null;
        return count;
    }

    static String change(String sql) {
        Change now = change;
        if (now == null || !sql.contains(now.place().sqlPart())) {
            return sql;
        }
        String changed = now.strength() == Strength.GONE ? withoutLock(sql) : weaker(sql);
        if (changed.equals(sql) || !now.place().method().equals(caller())) {
            return sql;
        }
        now.count().incrementAndGet();
        return changed;
    }

    private static String withoutLock(String sql) {
        String rest = ROW.matcher(sql).replaceAll(" -- ");
        // The parameter stays, so the statement takes the same values as before.
        return ADVISORY.matcher(rest).replaceAll("abs(");
    }

    private static String weaker(String sql) {
        return ROW.matcher(sql)
                .replaceAll(lock -> lock.group(1).equalsIgnoreCase("share") ? " for key share" : " for share")
                .replace("pg_advisory_xact_lock(", "pg_advisory_xact_lock_shared(");
    }

    /** The method of ours that is nearest to the SQL, without the repositories and proxies between them. */
    private static String caller() {
        return StackWalker.getInstance()
                .walk(frames -> frames.filter(LockSwitch::isOurs)
                        .map(frame -> frame.getClassName()
                                        .substring(frame.getClassName().lastIndexOf('.') + 1)
                                + "."
                                + frame.getMethodName().replaceAll("^lambda\\$(.+)\\$\\d+$", "$1"))
                        .findFirst()
                        .orElse(""));
    }

    private static boolean isOurs(StackFrame frame) {
        String name = frame.getClassName();
        return name.startsWith("com.ticketledger.")
                && !name.startsWith("com.ticketledger.support.")
                && !name.startsWith("com.ticketledger.domain.repository.")
                && !name.contains("$$");
    }
}
