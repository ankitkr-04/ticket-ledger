package com.ticketledger.service.booking;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.config.properties.BookingProperties;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;

/** All jobs share one thread, so thousands of tickets must not keep the others waiting. */
class BookingCompletionTimeBudgetTest {

    private static final UUID FIRST = new UUID(0, 1);
    private static final UUID SECOND = new UUID(0, 2);
    private static final Duration SHORT = Duration.ofMillis(50);

    private final BookingRepository repository = mock(BookingRepository.class);

    @BeforeEach
    void twoTicketsWaitInOnePage() {
        var refunded = new Booking();
        refunded.setStatus(BookingStatus.REFUNDED); // Nothing to do, which is enough here.
        when(repository.findTicketsOfShowsThatAreOver(any(), any(), any()))
                .thenReturn(List.of(FIRST, SECOND))
                .thenReturn(List.of());
        when(repository.findByIdWithLock(any())).thenReturn(Optional.of(refunded));
    }

    /** The first one takes until the time is up, on every computer. */
    @Test
    void nothingIsBegunWhenTheTimeIsUp() {
        when(repository.findByIdWithLock(FIRST)).thenAnswer(call -> {
            Instant timeIsUp = Instant.now().plus(SHORT);
            while (Instant.now().isBefore(timeIsUp)) {
                Thread.onSpinWait();
            }
            return Optional.empty();
        });

        runWith(SHORT);

        verify(repository, never()).findByIdWithLock(SECOND);
    }

    @Test
    void everythingIsDoneWithinTheTime() {
        runWith(Duration.ofHours(1));

        verify(repository).findByIdWithLock(FIRST);
        verify(repository).findByIdWithLock(SECOND);
    }

    private void runWith(Duration timeBudget) {
        Duration any = Duration.ofMinutes(10);
        var properties = new BookingProperties(
                any,
                any,
                any,
                Currency.getInstance("INR"),
                any,
                new BookingProperties.Cleanup(any, any, any, any, any, any),
                new BookingProperties.Completion(any, 2, timeBudget, any, any));
        new BookingCompletionService(
                        repository,
                        mock(ShowtimeRepository.class),
                        new TransactionTemplate(mock(PlatformTransactionManager.class)),
                        properties)
                .completeTickets();
    }
}
