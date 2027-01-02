package com.ticketledger.service.scheduler;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.ticketledger.config.properties.MailDeliveryProperties.Delivery;
import com.ticketledger.domain.repository.MailRepository;
import com.ticketledger.service.mail.DeliveryResult.Sent;
import com.ticketledger.service.mail.MailOutbox;
import com.ticketledger.service.mail.MailProcessor;
import com.ticketledger.support.MailSettings;

class MailSchedulerTest {

    private static final Duration TIME_BUDGET = Duration.ofMillis(50);

    private final MailRepository repository = mock(MailRepository.class);
    private final MailProcessor processor = mock(MailProcessor.class);

    /** Releasing expired holds waits for the same thread. */
    @Test
    void slowMailServerDoesNotKeepTheOtherJobsWaiting() {
        UUID slow = UUID.randomUUID();
        UUID next = UUID.randomUUID();
        when(repository.findDue(any(), any(), any())).thenReturn(List.of(slow, next));
        when(processor.process(slow)).thenAnswer(call -> {
            Thread.sleep(TIME_BUDGET.plusMillis(10));
            return Optional.of(new Sent());
        });

        new MailScheduler(
                        repository,
                        processor,
                        mock(MailOutbox.class),
                        MailSettings.of(Delivery.LOCAL, 1, TIME_BUDGET, TIME_BUDGET))
                .sendDueMails();

        verify(processor).process(slow);
        verify(processor, never()).process(next);
    }
}
