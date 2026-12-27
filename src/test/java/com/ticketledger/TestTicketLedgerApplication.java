package com.ticketledger;

import org.springframework.boot.SpringApplication;

import com.ticketledger.support.PostgresTestConfiguration;

/** Runs the application on a throw-away database: {@code ./gradlew bootTestRun}. */
public class TestTicketLedgerApplication {

    public static void main(String[] args) {
        SpringApplication.from(TicketLedgerApplication::main)
                .with(PostgresTestConfiguration.class)
                .run(args);
    }
}
