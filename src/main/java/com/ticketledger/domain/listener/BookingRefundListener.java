package com.ticketledger.domain.listener;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.enums.AdminLogStatus;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.event.BookingRefundEvent;
import com.ticketledger.domain.event.LatePaymentRefusedEvent;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.service.AdminAuditLogService;
import com.ticketledger.service.gateway.GatewayRefund;
import com.ticketledger.service.gateway.PaymentGateway;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
public class BookingRefundListener {

    private final PaymentGateway paymentGateway;
    private final PaymentRepository paymentRepository;
    private final BookingRepository bookingRepository;
    private final AdminAuditLogService adminAuditLogService;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void refundLatePayment(LatePaymentRefusedEvent event) {
        UUID bookingId = event.bookingId();
        try {
            Payment payment = paymentRepository
                    .findFirstByBookingIdAndStatus(bookingId, PaymentStatus.SUCCESS)
                    .orElseThrow(() -> new IllegalStateException(
                            "No successful payment found to refund for booking " + bookingId));

            GatewayRefund refund = paymentGateway.refundPayment(
                    payment.requireProviderTransactionId(), payment.getAmount(), "late-payment-" + bookingId);

            transactionTemplate.executeWithoutResult(status -> recordRefund(payment.getId(), bookingId, refund));
            log.info("Late payment of booking {} refunded as {}", bookingId, refund.providerRefundId());
        } catch (Exception e) {
            log.error("Refund of the late payment of booking {} failed", bookingId, e);
            transactionTemplate.executeWithoutResult(status -> askForHelp(bookingId, e.getMessage()));
        }
    }

    private void recordRefund(UUID paymentId, UUID bookingId, GatewayRefund refund) {
        Payment payment = paymentRepository.findByIdWithLock(paymentId).orElseThrow();
        payment.setStatus(PaymentStatus.REFUNDED);
        payment.setProviderRefundId(refund.providerRefundId());

        Booking booking = bookingRepository.findByIdWithLock(bookingId).orElseThrow();
        booking.transitionTo(BookingStatus.REFUNDED);

        eventPublisher.publishEvent(new BookingRefundEvent(
                bookingId,
                booking.getUser().getEmail(),
                refund.amount(),
                Objects.requireNonNullElse(booking.getSystemCancellationReason(), "Paid after the hold had ended."),
                Instant.now()));
    }

    /** We owe this customer money, so an admin has to see it. See docs/failure-recovery.md. */
    private void askForHelp(UUID bookingId, @Nullable String error) {
        Booking booking = bookingRepository.findByIdWithLock(bookingId).orElseThrow();
        booking.transitionTo(BookingStatus.REFUND_REQUIRED_MANUAL);
        adminAuditLogService.logSystemAction(
                bookingId,
                AdminLogAction.AUTO_RECLAMATION_REFUND_FAILED,
                AdminLogStatus.FAILED,
                "Automated refund failed. Manual intervention required. Reason: " + error);
    }
}
