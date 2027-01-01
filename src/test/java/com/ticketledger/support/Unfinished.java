package com.ticketledger.support;

import static org.awaitility.Awaitility.await;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;

import com.zaxxer.hikari.HikariDataSource;

/** Puts a request exactly between a change of somebody else and its commit, where a race would only sometimes put it. */
public final class Unfinished {

    private Unfinished() {}

    /**
     * Runs the SQL, starts the request, and commits as soon as the request waits for a lock or has its answer already.
     * A request without a guard does not wait, and then has decided about old data.
     */
    public static <T> T change(DataSource dataSource, String sql, Callable<T> request) throws Exception {
        var jdbc = new JdbcTemplate(dataSource);
        try (Connection outside = outsideThePool(dataSource);
                var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            outside.createStatement().execute(sql);
            Future<T> answer = executor.submit(request);
            await().until(() -> answer.isDone()
                    || jdbc.queryForObject(
                            "SELECT count(*) > 0 FROM pg_stat_activity WHERE wait_event_type = 'Lock'", Boolean.class));
            outside.commit();
            return answer.get();
        }
    }

    /** Runs the SQL, starts the request, and commits after that time. */
    public static <T> T keptFor(Duration time, DataSource dataSource, String sql, Callable<T> request)
            throws Exception {
        try (Connection outside = outsideThePool(dataSource);
                var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            outside.createStatement().execute(sql);
            Future<T> answer = executor.submit(request);
            Thread.sleep(time);
            outside.commit();
            return answer.get();
        }
    }

    private static Connection outsideThePool(DataSource dataSource) throws SQLException {
        var pool = dataSource.unwrap(HikariDataSource.class);
        Connection connection = DriverManager.getConnection(pool.getJdbcUrl(), pool.getUsername(), pool.getPassword());
        connection.setAutoCommit(false);
        return connection;
    }
}
