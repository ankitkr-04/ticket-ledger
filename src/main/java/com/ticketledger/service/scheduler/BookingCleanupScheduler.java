package com.ticketledger.service.scheduler;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.ticketledger.config.BookingProperties;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.dto.PaymentWebhookRequest;
import com.ticketledger.service.booking.BookingExpirationService;
import com.ticketledger.service.booking.BookingPaymentService;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.ProviderPayment;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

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
    private final PaymentRepository paymentRepository;
    private final PaymentGateway paymentGateway;

    @Scheduled(fixedDelayString = "${ticketledger.booking.cleanup.interval}")
    @SchedulerLock(
            name = "BookingCleanupScheduler_cleanupAndVerifyExpiredBookings",
            lockAtLeastFor = "${ticketledger.booking.cleanup.lock-at-least-for}",
            lockAtMostFor = "${ticketledger.booking.cleanup.lock-at-most-for}")
    public void cleanupAndVerifyExpiredBookings() {
        Instant threshold = Instant.now().minus(bookingProperties.cleanup().safetyBuffer());
        UUID cursor = NIL_UUID;
        int totalProcessed = 0;

        // The cursor moves past bookings that stay HELD, because Stripe is undecided or the attempt failed.
        // Reading them again would keep this loop, and the job lock, alive forever. The next run retries them.
        List<Booking> batch;
        do {
            batch = bookingRepository.findExpiredPage(
                    BookingStatus.HELD, threshold, cursor, PageRequest.ofSize(PAGE_SIZE));
            for (Booking booking : batch) {
                cursor = booking.getId();
                try {
                    processCleanup(booking);
                    totalProcessed++;
                } catch (Exception e) {
                    log.error("Cleanup failed for booking {}: {}", booking.getId(), e.getMessage());
                }
            }
        } while (batch.size() == PAGE_SIZE);

        if (totalProcessed > 0) {
            log.info("Cleanup processed {} expired bookings", totalProcessed);
        }
    }

    private void processCleanup(Booking booking) {
        Payment payment = paymentRepository
                .findFirstByBookingIdOrderByCreatedAtDesc(booking.getId())
                .orElse(null);
        String transactionId = payment == null ? null : payment.getProviderTransactionId();
        if (payment == null || transactionId == null) {
            log.info("Expiring booking {}: the customer never started to pay", booking.getId());
            bookingExpirationService.expireBooking(booking.getId());
            return;
        }

        // The customer may have paid without the webhook having reached us.
        ProviderPayment atProvider = paymentGateway.verifyPaymentStatus(transactionId);
        switch (atProvider.status()) {
            case SUCCESS -> {
                log.info("Booking {} was paid, but its webhook never arrived", booking.getId());
                // The same path as the webhook, so that the payment is recorded too and can be refunded later.
                bookingPaymentService.processPaymentWebhook(new PaymentWebhookRequest(
                        payment.getId(), PaymentStatus.SUCCESS, transactionId, atProvider.received()));
            }
            case FAILED -> {
                log.info("Expiring booking {}: the payment failed", booking.getId());
                bookingExpirationService.expireBooking(booking.getId());
            }
            default -> log.debug("Payment of booking {} is still open", booking.getId());
        }
    }
}
