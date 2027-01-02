package com.ticketledger.support;

import java.util.function.Consumer;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.zaxxer.hikari.HikariDataSource;

/**
 * The strong user of the database, for what the application itself may not do: empty or change tables, and make a
 * database. Everything else in a test runs as the application, otherwise nobody notices a missing right.
 */
public final class DatabaseOwner implements AutoCloseable {

    static final String DATA_SOURCE = "ownerDataSource";
    static final String TRANSACTIONS = "ownerTransactions";

    private final HikariDataSource connections = new HikariDataSource();
    private final JdbcTemplate jdbc = new JdbcTemplate(connections);

    DatabaseOwner(PostgreSQLContainer postgres) {
        connections.setJdbcUrl(postgres.getJdbcUrl());
        connections.setUsername(postgres.getUsername());
        connections.setPassword(postgres.getPassword());
        connections.setPoolName("owner");
        connections.setMaximumPoolSize(2);
        connections.addDataSourceProperty("options", "-c lock_timeout=3s");
    }

    public void execute(String sql) {
        jdbc.execute(sql);
    }

    /** Takes everything back at the end. */
    public void tryOut(Consumer<JdbcTemplate> changes) {
        new TransactionTemplate(transactionManager()).executeWithoutResult(status -> {
            changes.accept(jdbc);
            status.setRollbackOnly();
        });
    }

    DataSource dataSource() {
        return connections;
    }

    JdbcTransactionManager transactionManager() {
        return new JdbcTransactionManager(connections);
    }

    @Override
    public void close() {
        connections.close();
    }
}
