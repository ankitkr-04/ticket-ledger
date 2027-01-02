package com.ticketledger.service.scheduler;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.config.properties.KeepFor;
import com.ticketledger.config.properties.RetentionProperties;
import com.ticketledger.exception.NoFreeConnection;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Deletes what nobody needs any more, in small transactions. Leaves out rows that somebody uses at this moment, so it
 * waits for nobody. May run twice at the same time.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OldData {

    /**
     * A login from a new device is noticed by comparing it with old sessions. So the newest one stays, or a stranger
     * could come into an account that nobody has used for long, without a mail to its owner.
     */
    private static final String NOT_THE_NEWEST_OF_ITS_USER = """
            EXISTS (SELECT 1 FROM sessions newer
                    WHERE newer.user_id = o.user_id AND (newer.created_at, newer.id) > (o.created_at, o.id))
            """;

    /** The end of a refund, which can come weeks later, still looks for its entry. */
    private static final String NO_RUNNING_REFUND = "o.status <> 'INITIATED'";

    private final JdbcClient jdbc;
    private final TransactionTemplate transactionTemplate;
    private final RetentionProperties properties;

    /** What does not fit into one run waits for the next one. */
    public void delete() {
        Instant now = Instant.now();
        Instant stopAt = now.plus(properties.timeBudget());
        List<Deletion> unfinished = new ArrayList<>();
        // Goes with its refresh tokens.
        add(
                unfinished,
                properties.endedLogins(),
                now,
                "sessions",
                "LEAST(o.revoked_at, o.expires_at)",
                NOT_THE_NEWEST_OF_ITS_USER);
        add(unfinished, properties.providerMessages(), now, "webhook_events", "o.received_at", "TRUE");
        add(unfinished, properties.securityLog(), now, "security_events", "o.created_at", "TRUE");
        add(
                unfinished,
                properties.adminLog(),
                now,
                "admin_audit_log",
                "COALESCE(o.completed_at, o.created_at)",
                NO_RUNNING_REFUND);
        unfinished.add(new Deletion("idempotency_keys", "o.expires_at", "TRUE", now));
        List<Deletion> all = List.copyOf(unfinished);
        // In turns, so that one table with very much in it does not keep the others waiting for many runs.
        while (!unfinished.isEmpty() && Instant.now().isBefore(stopAt)) {
            unfinished.removeIf(deletion -> !deletion.hasDeletedFullBatch());
        }
        all.stream()
                .filter(deletion -> deletion.deleted > 0)
                .forEach(deletion -> log.info(
                        "Deleted {} old rows of {}{}",
                        deletion.deleted,
                        deletion.table,
                        unfinished.contains(deletion) ? ", the others wait for the next run" : ""));
    }

    private void add(List<Deletion> deletions, KeepFor kept, Instant now, String table, String time, String condition) {
        kept.limit().ifPresent(limit -> deletions.add(new Deletion(table, time, condition, now.minus(limit))));
    }

    /** The last row of a batch. The next one begins after it and does not look again at rows that stay. */
    private record Place(Instant time, UUID id, int count) {}

    /** What one run does with one table. */
    private final class Deletion {

        private final String table;
        private final String sql;
        private final Instant before;
        private Place last = new Place(Instant.EPOCH, new UUID(0, 0), 0);
        private int deleted;

        /**
         * @param time SQL for the moment since which a row is old
         * @param condition SQL for what else must be true
         */
        Deletion(String table, String time, String condition, Instant before) {
            this.table = table;
            this.before = before;
            this.sql = """
                    WITH old AS (
                        SELECT o.id, %2$s AS since FROM %1$s o
                        WHERE %2$s < :before AND (%2$s, o.id) > (:lastTime, :lastId) AND %3$s
                        ORDER BY %2$s, o.id LIMIT :count FOR UPDATE SKIP LOCKED),
                    gone AS (DELETE FROM %1$s USING old WHERE %1$s.id = old.id)
                    SELECT since, id, count(*) OVER () AS count FROM old ORDER BY since DESC, id DESC LIMIT 1
                    """.formatted(table, time, condition);
        }

        /** @return false if there is nothing left, or if it failed. Then the next run tries again. */
        boolean hasDeletedFullBatch() {
            try {
                Optional<Place> reached = transactionTemplate.execute(status -> jdbc.sql(sql)
                        .param("before", Timestamp.from(before))
                        .param("lastTime", Timestamp.from(last.time()))
                        .param("lastId", last.id())
                        .param("count", properties.batchSize())
                        .query((row, number) -> new Place(
                                row.getTimestamp("since").toInstant(),
                                row.getObject("id", UUID.class),
                                row.getInt("count")))
                        .optional());
                reached.ifPresent(place -> {
                    last = place;
                    deleted += place.count();
                });
                return reached.isPresent() && last.count() == properties.batchSize();
            } catch (RuntimeException e) {
                NoFreeConnection.rethrow(e);
                log.error("Old rows of {} were not deleted. The next run tries again.", table, e);
                return false;
            }
        }
    }
}
