package com.ticketledger.service.scheduler;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.ticketledger.config.BookingProperties;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.service.booking.BookingExpirationService;
import com.ticketledger.service.booking.SeatReclamationService;
import com.ticketledger.service.gateway.PaymentGateway;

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
    private final SeatReclamationService seatReclamationService;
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

        // Bookings left HELD (gateway PENDING, or processing threw) must not re-enter
        // this sweep,
        // otherwise the loop never drains while holding the ShedLock. The next
        // scheduled run retries them.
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
        // Get the latest payment attempt
        var paymentOpt = paymentRepository.findFirstByBookingIdOrderByCreatedAtDesc(booking.getId());

        // Path A: FAST PATH - No gateway transaction ever started
        if (paymentOpt.isEmpty() || paymentOpt.get().getProviderTransactionId() == null) {
            log.info("Fast-path expiring abandoned booking: {}", booking.getId());
            bookingExpirationService.expireBooking(booking.getId());
            return;
        }

        // Path B: VERIFICATION PATH - Check Stripe for late success
        String providerId = paymentOpt.get().getProviderTransactionId();
        PaymentStatus gatewayStatus = paymentGateway.verifyPaymentStatus(providerId);

        switch (gatewayStatus) {
            case SUCCESS -> {
                log.info("Late success detected for {}. Triggering reclamation (Bump).", booking.getId());
                seatReclamationService.reclaimOrBumpSeats(booking.getId());
            }
            case FAILED -> {
                log.info("Gateway confirmed failure for {}. Expiring hold.", booking.getId());
                bookingExpirationService.expireBooking(booking.getId());
            }
            case PENDING -> {
                // Do nothing. Wait for next run to give the user/webhook more time.
                log.debug("Payment for {} still pending at gateway. Skipping.", booking.getId());
            }

            default -> {
                log.warn("Unknown payment status {} for booking {}. Skipping.", gatewayStatus, booking.getId());
            }
        }
    }
}
