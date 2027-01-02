package com.ticketledger.service.scheduler;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.ticketledger.config.properties.RefundProperties;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.service.refund.RefundProcessor;

class RefundSchedulerTest {

    private static final Duration TIME_BUDGET = Duration.ofMillis(50);
    private static final Duration ANY = Duration.ofMinutes(2);

    private final RefundRepository repository = mock(RefundRepository.class);
    private final RefundProcessor processor = mock(RefundProcessor.class);

    /** Releasing expired holds waits for the same thread. */
    @Test
    void slowStripeDoesNotKeepTheOtherJobsWaiting() {
        UUID slow = UUID.randomUUID();
        UUID next = UUID.randomUUID();
        when(repository.findDue(any(), any())).thenReturn(List.of(slow, next));
        doAnswer(call -> {
                    Thread.sleep(TIME_BUDGET.plusMillis(10));
                    return null;
                })
                .when(processor)
                .process(slow);

        job(50).processDueRefunds();

        verify(processor).process(slow);
        verify(processor, never()).process(next);
        verify(repository, never()).findToLookAgain(any(), any());
    }

    @Test
    void secondLooksWaitWhileMoreRefundsMayBeDue() {
        when(repository.findDue(any(), any())).thenReturn(List.of(UUID.randomUUID(), UUID.randomUUID()));

        job(2).processDueRefunds();
        verify(repository, never()).findToLookAgain(any(), any());

        job(3).processDueRefunds();
        verify(repository).findToLookAgain(any(), any());
    }

    private RefundScheduler job(int batchSize) {
        return new RefundScheduler(
                repository,
                processor,
                new RefundProperties(ANY, batchSize, TIME_BUDGET, ANY, ANY, ANY, ANY, ANY, List.of(ANY), ANY, ANY));
    }
}
