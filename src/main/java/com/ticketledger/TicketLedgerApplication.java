package com.ticketledger;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.resilience.annotation.EnableResilientMethods;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableResilientMethods // Without it, @Retryable has no effect.
@ConfigurationPropertiesScan
public class TicketLedgerApplication {

    public static void main(String[] args) {
        SpringApplication.run(TicketLedgerApplication.class, args);
    }
}
