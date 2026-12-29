package com.ticketledger.service.mail;

import java.util.Locale;

import org.springframework.stereotype.Component;

import com.ticketledger.domain.enums.MailStatus;
import com.ticketledger.domain.repository.MailRepository;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

@Component
public class MailMetrics {

    private final MeterRegistry registry;

    public MailMetrics(MeterRegistry registry, MailRepository mailRepository) {
        this.registry = registry;
        Gauge.builder("business.mail.waiting", mailRepository, mails -> mails.countByStatus(MailStatus.WAITING))
                .description("Mails that are not sent yet")
                .register(registry);
    }

    /** @param status after the attempt. WAITING: it failed and is repeated later. */
    public void countAttempt(MailStatus status) {
        registry.counter("business.mail.attempt", "status", status.name().toLowerCase(Locale.ROOT))
                .increment();
    }
}
