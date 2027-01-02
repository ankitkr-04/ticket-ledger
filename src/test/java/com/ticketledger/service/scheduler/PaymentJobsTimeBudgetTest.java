package com.ticketledger.service.scheduler;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.ticketledger.config.properties.BookingProperties;
import com.ticketledger.config.properties.PaymentProperties;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.BookingRepository.EndedHold;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.PaymentRepository.Unsettled;
import com.ticketledger.service.booking.BookingExpirationService;
import com.ticketledger.service.booking.BookingPaymentService;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.PaymentGateways;
import com.ticketledger.service.gateway.ProviderPayment;

/** All jobs share one thread, so a slow provider must not keep the others waiting. */
class PaymentJobsTimeBudgetTest {

    private static final Duration TIME_BUDGET = Duration.ofMillis(50);
    private static final Duration ANY = Duration.ofMinutes(2);

    private final PaymentGateway gateway = mock(PaymentGateway.class);
    private final BookingPaymentService paymentService = mock(BookingPaymentService.class);
    private final BookingExpirationService expirationService = mock(BookingExpirationService.class);
    private final PaymentProperties paymentProperties = new PaymentProperties(
            PaymentProvider.STRIPE,
            BigDecimal.ONE,
            BigDecimal.TEN,
            new PaymentProperties.FollowUp(ANY, 50, TIME_BUDGET, ANY, ANY, ANY, ANY));
    private final PaymentGateways gateways = new PaymentGateways(Map.of("STRIPE", gateway), paymentProperties);

    @BeforeEach
    void firstAnswerIsSlow() {
        when(gateway.lookUp("pi_slow")).thenAnswer(call -> {
            Thread.sleep(TIME_BUDGET.plusMillis(10));
            return ProviderPayment.of(ProviderPaymentState.CLOSED);
        });
    }

    @Test
    void onlyHoldsThatMayStillWaitAreLeftWhenTheTimeIsUp() {
        EndedHold slow = endedHold("pi_slow");
        EndedHold tooLate = endedHold("pi_too_late");
        EndedHold mayWait = endedHold("pi_may_wait", Instant.now().minusSeconds(1));
        EndedHold neverOpened = endedHold(null);
        BookingRepository repository = mock(BookingRepository.class);
        when(repository.findEndedHolds(any(), any(), any())).thenReturn(List.of(slow, tooLate, mayWait, neverOpened));
        BookingProperties properties = new BookingProperties(
                ANY,
                ANY,
                ANY,
                Currency.getInstance("INR"),
                ANY,
                new BookingProperties.Cleanup(ANY, ANY, ANY, TIME_BUDGET, ANY, ANY),
                new BookingProperties.Completion(ANY, 1, ANY, ANY, ANY));

        new BookingCleanupScheduler(properties, expirationService, paymentService, repository, gateways)
                .cleanupAndVerifyExpiredBookings();

        verify(expirationService).expireBooking(slow.bookingId());
        verify(gateway, never()).lookUp("pi_too_late");
        verify(expirationService).expireBooking(tooLate.bookingId());
        verify(gateway, never()).lookUp("pi_may_wait");
        verify(expirationService, never()).expireBooking(mayWait.bookingId());
        verify(expirationService).expireBooking(neverOpened.bookingId());
    }

    @Test
    void followUpStopsWhenTheTimeIsUp() {
        PaymentRepository repository = mock(PaymentRepository.class);
        when(repository.findUnsettled(any(), any())).thenReturn(List.of(unsettled("pi_slow"), unsettled("pi_next")));

        new PaymentFollowUpScheduler(repository, paymentService, gateways, paymentProperties).settlePayments();

        verify(gateway).lookUp("pi_slow");
        verify(gateway, never()).lookUp("pi_next");
    }

    private static EndedHold endedHold(String transactionId) {
        return endedHold(transactionId, Instant.now().minus(ANY.multipliedBy(5)));
    }

    private static EndedHold endedHold(String transactionId, Instant heldUntil) {
        return new EndedHold(
                UUID.randomUUID(),
                heldUntil,
                Instant.now().plus(ANY),
                UUID.randomUUID(),
                PaymentProvider.STRIPE,
                transactionId);
    }

    private static Unsettled unsettled(String transactionId) {
        return new Unsettled(UUID.randomUUID(), PaymentProvider.STRIPE, transactionId);
    }
}
