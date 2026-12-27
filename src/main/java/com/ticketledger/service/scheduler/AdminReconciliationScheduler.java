package com.ticketledger.service.scheduler;

import java.time.Instant;
import java.util.List;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.config.AdminProperties;
import com.ticketledger.domain.entity.AdminAuditLog;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.BookingSeat;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Seat;
import com.ticketledger.domain.enums.AdminLogStatus;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.SeatStatus;
import com.ticketledger.domain.event.BookingRefundEvent;
import com.ticketledger.domain.repository.AdminAuditLogRepository;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.SeatRepository;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.PermanentGatewayException;
import com.ticketledger.service.EmailService;
import com.ticketledger.service.gateway.GatewayRefund;
import com.ticketledger.service.gateway.PaymentGateway;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

/**
 * Finishes admin refunds that were interrupted between the first commit and the answer from Stripe.
 *
 * <p>It repeats the call with the original idempotency key: if the refund already happened, Stripe returns
 * that result instead of paying twice.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AdminReconciliationScheduler {

    public final PlatformTransactionManager transactionManager;
    private final AdminAuditLogRepository adminAuditLogRepository;
    private final BookingRepository bookingRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final PaymentRepository paymentRepository;
    private final SeatRepository seatRepository;
    private final PaymentGateway paymentGateway;
    private final EmailService emailService;
    private final ApplicationEventPublisher eventPublisher;
    private final AdminProperties adminProperties;

    @Scheduled(fixedDelayString = "${ticketledger.admin.reconciliation.interval}")
    @SchedulerLock(name = "AdminReconciliationScheduler_reconcilePayments")
    public void reconcileOrphanedRefunds() {
        Instant threshold = Instant.now().minus(adminProperties.reconciliation().stuckAfter());
        int processedCount = 0;
        int maxBatchSize = adminProperties.reconciliation().maxBatchSize();

        // One transaction per record: a failure must not undo the refunds that were already finished.
        while (processedCount < maxBatchSize) {
            boolean recordProcessed = processNextStuckJob(threshold);
            if (!recordProcessed) {
                break;
            }
            processedCount++;
        }

        if (processedCount > 0) {
            log.info("Reconciled {} stuck admin operations", processedCount);
        }
    }

    /**
     * Opens its transaction by hand: the scheduled method calls it from inside this class, where
     * {@code @Transactional} has no effect.
     *
     * @return false if nothing is left to do
     */
    public boolean processNextStuckJob(Instant threshold) {
        TransactionTemplate requiresNew = new TransactionTemplate(
                transactionManager, new DefaultTransactionDefinition(TransactionDefinition.PROPAGATION_REQUIRES_NEW));

        return Boolean.TRUE.equals(requiresNew.execute(status -> {
            var stuckLogOpt = adminAuditLogRepository.findNextStuckJobWithLock(threshold);
            if (stuckLogOpt.isEmpty()) {
                return false;
            }
            processStuckLog(stuckLogOpt.get());
            return true;
        }));
    }

    private void processStuckLog(AdminAuditLog auditLog) {
        log.info("Reconciling AdminAuditLog ID: {}", auditLog.getId());

        try {
            ReconciliationContext ctx = validateAndFetchContext(auditLog);
            GatewayRefund response = executeRefund(ctx);
            completeRefund(ctx, response);
            log.info("Reconciled ID {} as COMPLETED", auditLog.getId());

            alertAdmin(
                    auditLog,
                    "Refund Auto-Reconciled",
                    "The system successfully reconciled a stuck refund operation.\n" + "Audit Log ID: "
                            + auditLog.getId() + "\n" + "Booking ID: "
                            + ctx.booking.getId() + "\n" + "Refund ID: "
                            + response.providerRefundId());

        } catch (PermanentGatewayException e) {
            handlePermanentFailure(auditLog, e);
        } catch (ApplicationException | IllegalStateException e) {
            handleRetryableFailure(auditLog, e);
        } catch (Exception e) {
            handleUnknownFailure(auditLog, e);
        }
    }

    private record ReconciliationContext(
            AdminAuditLog auditLog, Booking booking, Payment payment, String idempotencyKey) {}

    private ReconciliationContext validateAndFetchContext(AdminAuditLog auditLog) {
        Booking target = auditLog.getBooking();
        if (target == null) {
            throw new IllegalStateException("Skipping log ID " + auditLog.getId() + " - no booking target");
        }

        Booking booking = bookingRepository
                .findByIdWithLock(target.getId())
                .orElseThrow(() -> new IllegalStateException("No booking found for booking ID: " + target.getId()));

        Payment payment = paymentRepository
                .findByBookingId(booking.getId())
                .orElseThrow(() -> new IllegalStateException("No payment found for booking ID: " + booking.getId()));

        String idempotencyKey = auditLog.getIdempotencyKey();
        if (idempotencyKey == null) {
            markAsFailed(auditLog, booking, "No idempotency key found for reconciliation");
            throw new IllegalStateException("No idempotency key found");
        }

        return new ReconciliationContext(auditLog, booking, payment, idempotencyKey);
    }

    private GatewayRefund executeRefund(ReconciliationContext ctx) {
        return paymentGateway.refundPayment(
                ctx.payment.requireProviderTransactionId(), ctx.payment.getAmount(), ctx.idempotencyKey);
    }

    private void completeRefund(ReconciliationContext ctx, GatewayRefund response) {
        completeRefund(ctx.auditLog, ctx.booking, response);
    }

    private void handlePermanentFailure(AdminAuditLog auditLog, Exception e) {
        log.error("Permanent error reconciling log ID: {}", auditLog.getId(), e);
        if (auditLog.getBooking() != null) {
            bookingRepository
                    .findByIdWithLock(auditLog.getBooking().getId())
                    .ifPresent(booking -> markAsPermanentFailure(
                            auditLog, booking, "Permanent reconciliation failure: " + e.getMessage()));
        }
        alertAdmin(
                auditLog,
                "Refund Reconciliation Permanently Failed",
                "Manual intervention required.\nError: " + e.getMessage());
    }

    private void handleRetryableFailure(AdminAuditLog auditLog, Exception e) {
        log.error("Retryable/Business error reconciling log ID: {}", auditLog.getId(), e);
        if (auditLog.getBooking() != null) {
            bookingRepository
                    .findByIdWithLock(auditLog.getBooking().getId())
                    .ifPresent(booking -> markAsFailed(auditLog, booking, "Reconciliation failed: " + e.getMessage()));
        }
        alertAdmin(auditLog, "Refund Reconciliation FAILED", "Manual intervention required.\nError: " + e.getMessage());
    }

    private void handleUnknownFailure(AdminAuditLog auditLog, Exception e) {
        log.error("Unknown error reconciling log ID: {}", auditLog.getId(), e);
        if (auditLog.getBooking() != null) {
            bookingRepository
                    .findByIdWithLock(auditLog.getBooking().getId())
                    .ifPresent(booking -> markAsFailed(auditLog, booking, "Reconciliation failed: " + e.getMessage()));
        }
        alertAdmin(auditLog, "Refund Reconciliation FAILED", "Manual intervention required.\nError: " + e.getMessage());
    }

    private void completeRefund(AdminAuditLog auditLog, Booking booking, GatewayRefund response) {
        String originalReason = auditLog.getReason();

        booking.transitionTo(BookingStatus.REFUNDED);
        bookingRepository.save(booking);

        List<BookingSeat> bookingSeats = bookingSeatRepository.findByBookingId(booking.getId());
        bookingSeats.forEach(bs -> {
            Seat seat = bs.getSeat();
            seat.setStatus(SeatStatus.AVAILABLE);
            seatRepository.save(seat);
        });

        auditLog.markCompleted(PaymentProvider.STRIPE, response.providerRefundId());
        auditLog.setReason("Reconciled by Scheduler: " + response.status());
        adminAuditLogRepository.save(auditLog);

        eventPublisher.publishEvent(new BookingRefundEvent(
                booking.getId(),
                booking.getUser().getEmail(),
                response.amount(),
                originalReason != null ? originalReason : "Auto-reconciled by scheduler",
                Instant.now()));

        log.info("Released {} seats for booking {}", bookingSeats.size(), booking.getId());
    }

    private void markAsFailed(AdminAuditLog auditLog, Booking booking, String reason) {
        booking.transitionTo(BookingStatus.CONFIRMED);
        bookingRepository.save(booking);

        auditLog.markFailed();
        auditLog.setReason(auditLog.getReason() + " | ERROR: " + reason);
        adminAuditLogRepository.save(auditLog);

        log.warn("Reverted booking {} to CONFIRMED after reconciliation failure", booking.getId());
    }

    private void markAsPermanentFailure(AdminAuditLog auditLog, Booking booking, String reason) {
        booking.transitionTo(BookingStatus.REFUND_FAILED);
        bookingRepository.save(booking);

        auditLog.setStatus(AdminLogStatus.PERMANENT_FAILURE);
        auditLog.setCompletedAt(Instant.now());
        auditLog.setReason(auditLog.getReason() + " | ERROR: " + reason);
        adminAuditLogRepository.save(auditLog);

        log.warn(
                "Marked audit log {} as PERMANENT_FAILURE and moved booking {} to REFUND_FAILED",
                auditLog.getId(),
                booking.getId());
    }

    private void alertAdmin(AdminAuditLog auditLog, String subject, String body) {
        String recipient = null;
        if (auditLog.getAdminUser() != null) {
            recipient = auditLog.getAdminUser().getEmail();
        }

        if (recipient == null || recipient.isEmpty()) {
            recipient = adminProperties.alertEmail();
        }

        emailService.sendAdminAlert(recipient, subject, body);
    }
}
