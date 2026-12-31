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

import com.ticketledger.config.RefundProperties;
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

        new RefundScheduler(
                        repository,
                        processor,
                        new RefundProperties(ANY, 50, TIME_BUDGET, ANY, ANY, ANY, ANY, ANY, List.of(ANY), ANY, ANY))
                .processDueRefunds();

        verify(processor).process(slow);
        verify(processor, never()).process(next);
    }
}
