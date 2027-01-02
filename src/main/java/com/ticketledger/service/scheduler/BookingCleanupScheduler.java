package com.ticketledger.service.scheduler;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.ticketledger.config.properties.BookingProperties;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.BookingRepository.EndedHold;
import com.ticketledger.exception.NoFreeConnection;
import com.ticketledger.service.booking.BookingExpirationService;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.PaymentGateways;
import com.ticketledger.service.gateway.ProviderPayment;
import com.ticketledger.service.payment.BookingPaymentService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

/**
 * Ends holds that ran out: asks the provider, closes the payment, and only then frees the seats. If the answer is not
 * clear, the seats wait a little longer, but never without an end.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class BookingCleanupScheduler {
    private static final int PAGE_SIZE = 50;
    private static final UUID NIL_UUID = new UUID(0L, 0L);

    private final BookingProperties bookingProperties;
    private final BookingExpirationService bookingExpirationService;
    private final BookingPaymentService bookingPaymentService;
    private final BookingRepository bookingRepository;
    private final PaymentGateways gateways;

    @Scheduled(fixedDelayString = "${ticketledger.booking.cleanup.interval}")
    @SchedulerLock(
            name = "BookingCleanupScheduler_cleanupAndVerifyExpiredBookings",
            lockAtLeastFor = "${ticketledger.booking.cleanup.lock-at-least-for}",
            lockAtMostFor = "${ticketledger.booking.cleanup.lock-at-most-for}")
    public void cleanupAndVerifyExpiredBookings() {
        Instant threshold = Instant.now().minus(bookingProperties.cleanup().safetyBuffer());
        Questions questions = new Questions(bookingProperties.cleanup().timeBudget());
        UUID cursor = NIL_UUID;
        int totalProcessed = 0;

        // The cursor moves past bookings that stay HELD, because the provider is undecided or the attempt failed.
        // Reading them again would keep this loop, and the job lock, alive forever. The next run retries them.
        List<EndedHold> batch;
        do {
            batch = bookingRepository.findEndedHolds(threshold, cursor, Limit.of(PAGE_SIZE));
            for (EndedHold hold : batch) {
                cursor = hold.bookingId();
                try {
                    end(hold, questions);
                    totalProcessed++;
                } catch (RuntimeException e) {
                    NoFreeConnection.rethrow(e);
                    log.error("Cleanup failed for booking {}: {}", hold.bookingId(), e.getMessage());
                }
            }
        } while (batch.size() == PAGE_SIZE);

        if (questions.unasked > 0) {
            log.warn("A provider is silent or slow: {} holds wait for the next run", questions.unasked);
        }
        if (totalProcessed > 0) {
            log.info("Cleanup looked at {} holds that ran out", totalProcessed);
        }
    }

    private void end(EndedHold hold, Questions questions) {
        UUID paymentId = hold.paymentId();
        PaymentProvider provider = hold.provider();
        String transactionId = hold.providerTransactionId();
        if (paymentId == null || provider == null || transactionId == null) {
            log.info("Expiring booking {}: the customer never started to pay", hold.bookingId());
            bookingExpirationService.expireBooking(hold.bookingId());
            return;
        }
        boolean mayWait = Instant.now().isBefore(latestEndOf(hold));
        if (questions.isSilent(provider) || questions.isTimeUp()) {
            if (mayWait) {
                questions.countUnasked();
            } else {
                log.warn("Expiring booking {} unasked: {} is silent or slow", hold.bookingId(), provider);
                bookingExpirationService.expireBooking(hold.bookingId());
            }
            return;
        }

        ProviderPayment answer = ask(provider, transactionId, mayWait, questions);
        bookingPaymentService.recordAnswer(paymentId, transactionId, answer);
        switch (answer.state()) {
            case PAID -> log.info("Booking {} was paid without a message having reached us", hold.bookingId());
            case CLOSED -> bookingExpirationService.expireBooking(hold.bookingId());
            case OPEN, RUNNING, UNKNOWN -> {
                if (!mayWait) {
                    log.warn("Expiring booking {}, but its payment is {}", hold.bookingId(), answer.state());
                    bookingExpirationService.expireBooking(hold.bookingId());
                }
            }
        }
    }

    /** Looks first, because closing would also end the running check of a bank, which gets its extra time. */
    private ProviderPayment ask(PaymentProvider provider, String transactionId, boolean mayWait, Questions questions) {
        PaymentGateway gateway = gateways.of(provider);
        ProviderPayment answer = questions.note(provider, gateway.lookUp(transactionId));
        return switch (answer.state()) {
            case PAID, CLOSED -> answer;
            case OPEN -> questions.note(provider, gateway.close(transactionId));
            case RUNNING, UNKNOWN -> mayWait ? answer : questions.note(provider, gateway.close(transactionId));
        };
    }

    /** Counted from the end of the hold, which never moves. Nobody waits for a seat in a show that has begun. */
    private Instant latestEndOf(EndedHold hold) {
        Instant showStart = hold.showStart();
        if (showStart == null) {
            return hold.lockedUntil();
        }
        Instant end = hold.lockedUntil().plus(bookingProperties.cleanup().extraTime());
        return showStart.isBefore(end) ? showStart : end;
    }

    /** What one run has learned about the providers. All jobs share one thread, so a slow provider must not keep it. */
    private static final class Questions {
        private static final int MOST_SILENCES = 2;

        private final Instant stopAt;
        private final Map<PaymentProvider, Integer> silencesInARow = new EnumMap<>(PaymentProvider.class);
        private int unasked;

        Questions(Duration timeBudget) {
            this.stopAt = Instant.now().plus(timeBudget);
        }

        ProviderPayment note(PaymentProvider provider, ProviderPayment answer) {
            if (answer.state() == ProviderPaymentState.UNKNOWN) {
                silencesInARow.merge(provider, 1, Integer::sum);
            } else {
                silencesInARow.remove(provider);
            }
            return answer;
        }

        boolean isSilent(PaymentProvider provider) {
            return silencesInARow.getOrDefault(provider, 0) >= MOST_SILENCES;
        }

        void countUnasked() {
            unasked++;
        }

        boolean isTimeUp() {
            return !Instant.now().isBefore(stopAt);
        }
    }
}
