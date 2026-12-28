package com.ticketledger.service.refund;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.RefundProperties;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Refund;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.GatewayStatus;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.enums.RefundKind;
import com.ticketledger.domain.enums.RefundStatus;
import com.ticketledger.domain.event.AdminAlertEvent;
import com.ticketledger.domain.event.AutomaticRefundEvent;
import com.ticketledger.domain.event.BookingRefundEvent;
import com.ticketledger.domain.event.SecondChargeRefundedEvent;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.Money;
import com.ticketledger.service.AdminAuditLogService;
import com.ticketledger.service.booking.SeatOwnershipService;
import com.ticketledger.service.gateway.ProviderRefund;
import com.ticketledger.service.gateway.RefundAnswer;
import com.ticketledger.service.gateway.RefundAnswer.Accepted;
import com.ticketledger.service.gateway.RefundAnswer.Refused;
import com.ticketledger.service.gateway.RefundAnswer.Unclear;
import com.ticketledger.service.gateway.RefundOrder;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Keeps the books of a refund: the row, the booking, the payment, the seats and the audit entry change together.
 * Nothing here calls Stripe, because every method runs inside a transaction.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RefundLedger {

    private static final int MOST_DOUBLINGS = 20;
    private static final double SPREAD = 0.2;
    private static final String SECOND_CHARGE_HINT =
            "\nThe customer was charged twice, and this is the second payment. The ticket is not affected.";

    private final RefundRepository refundRepository;
    private final PaymentRepository paymentRepository;
    private final BookingRepository bookingRepository;
    private final UserRepository userRepository;
    private final SeatOwnershipService seatOwnershipService;
    private final AdminAuditLogService adminAuditLogService;
    private final ApplicationEventPublisher eventPublisher;
    private final RefundProperties properties;

    /**
     * A refund that the caller may work on alone for a while.
     *
     * @param maySend false if Stripe has accepted it, or could have forgotten our idempotency key
     */
    public record Claim(PaymentProvider provider, RefundOrder order, boolean maySend) {}

    /** The caller holds the locks on the payment and the booking. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID requestByAdmin(Booking booking, Payment payment, String reason, UUID adminId, UUID requestKey) {
        Refund refund = newRefund(RefundKind.ADMIN, booking, payment, reason);
        refund.setRequestedBy(userRepository.getReferenceById(adminId));
        refund.setRequestKey(requestKey);
        refundRepository.save(refund);

        booking.transitionTo(BookingStatus.REFUND_INITIATED);
        adminAuditLogService.logRefundStarted(refund, adminId, requestKey);
        return refund.getId();
    }

    /** The caller holds the locks on the payment and the booking. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestForLatePayment(Booking booking, Payment payment, String reason) {
        Refund refund = newRefund(RefundKind.LATE_PAYMENT, booking, payment, reason);
        refundRepository.save(refund);

        booking.transitionTo(BookingStatus.REFUND_REQUIRED);
        booking.setSystemCancellationReason(reason);
        adminAuditLogService.logLatePaymentRefused(booking, reason);
        eventPublisher.publishEvent(new AutomaticRefundEvent(refund.getId()));
    }

    /**
     * For a payment over other money than we asked for. Something is wrong that we do not understand, so we do not pay
     * back by ourselves. The caller holds the locks on the payment and the booking, and the hold is over.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestFromPerson(Booking booking, Payment payment, Money received, String reason) {
        Refund request = newRefund(RefundKind.LATE_PAYMENT, booking, payment, reason);
        request.setAmount(received.amount());
        request.setCurrency(received.currency());
        request.setStatus(RefundStatus.NEEDS_PERSON);
        request.setLastError(reason);
        Refund refund = refundRepository.save(request);

        booking.transitionTo(BookingStatus.REFUND_REQUIRED);
        booking.transitionTo(BookingStatus.REFUND_REQUIRED_MANUAL);
        booking.setSystemCancellationReason(reason);
        adminAuditLogService.logLatePaymentRefused(booking, reason);
        alert(refund, "A customer has paid a wrong amount and is owed the money", reason);
    }

    /**
     * For a charge that we did not open, on top of the one that we did. The caller holds the locks on the payment that
     * we opened and on the booking, and has just saved the second charge.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestForSecondCharge(Booking booking, Payment secondCharge, String reason) {
        Refund refund = refundRepository.save(newRefund(RefundKind.DUPLICATE_PAYMENT, booking, secondCharge, reason));
        eventPublisher.publishEvent(new AutomaticRefundEvent(refund.getId()));
    }

    /** @return empty if somebody else works on it, or it is not due or already finished */
    @Transactional
    public Optional<Claim> claim(UUID refundId) {
        Instant now = Instant.now();
        if (refundRepository.claim(refundId, now, now.plus(properties.lease())) == 0) {
            return Optional.empty();
        }
        Refund refund = refundRepository.findById(refundId).orElseThrow();
        RefundOrder order = new RefundOrder(
                refund.getId(),
                refund.getPayment().requireProviderTransactionId(),
                refund.getAmount(),
                refund.getCurrency(),
                refund.getProviderIdempotencyKey(),
                refund.getProviderRefundId());
        boolean keyIsRemembered = now.isBefore(startOf(refund).plus(properties.sendFor()));
        return Optional.of(new Claim(
                refund.getPayment().getProvider(), order, refund.getStatus() == RefundStatus.OPEN && keyIsRemembered));
    }

    /** Safe to call twice, late and in any order: what is finished stays as it is, apart from a refund that failed. */
    @Transactional
    public void record(UUID refundId, RefundAnswer answer) {
        Refund refund = lockWithOwners(refundId);
        switch (answer) {
            case Accepted(ProviderRefund found) -> recordFound(refund, found);
            case Refused(String reason) when refund.getStatus() == RefundStatus.OPEN -> refuse(refund, reason);
            case Refused(String reason) -> repeatLater(refund, reason);
            case Unclear(String reason) -> repeatLater(refund, reason);
        }
    }

    /**
     * For a refund whose result could not be saved. Touches only its own row, because one of the others may be the
     * cause. The next attempt asks Stripe again and finds what was not saved.
     */
    @Transactional
    public void recordOwnFailure(UUID refundId, String error) {
        Refund refund = refundRepository.findByIdWithLock(refundId).orElseThrow();
        if (!refund.isInProgress()) {
            return;
        }
        postpone(refund, error);
        if (isOverdue(refund)) {
            alertOnce(refund, "A refund cannot be saved", error);
        }
    }

    private Refund newRefund(RefundKind kind, Booking booking, Payment payment, String reason) {
        payment.requireProviderTransactionId();
        Refund refund = new Refund();
        refund.setBooking(booking);
        refund.setPayment(payment);
        refund.setAmount(payment.getAmount());
        refund.setCurrency(payment.getCurrency());
        refund.setKind(kind);
        refund.setReason(reason);
        refund.setBookingStatusBefore(booking.getStatus());
        refund.setProviderIdempotencyKey("refund-" + refund.getId());
        refund.setNextAttemptAt(Instant.now());
        return refund;
    }

    /** Payment, booking, refund: the lock order of docs/booking-lifecycle.md. */
    private Refund lockWithOwners(UUID refundId) {
        RefundRepository.Owners owners = refundRepository.findOwners(refundId).orElseThrow();
        paymentRepository.findByIdWithLock(owners.getPaymentId());
        bookingRepository.findByIdWithLock(owners.getBookingId());
        return refundRepository.findByIdWithLock(refundId).orElseThrow();
    }

    private void recordFound(Refund refund, ProviderRefund found) {
        if (found.status() == GatewayStatus.FAILED) {
            recordFailed(refund, found);
        } else if (refund.hasFailed(found.providerRefundId())) {
            log.info("Refund {}: ignoring an old message about {}", refund.getId(), found.providerRefundId());
        } else if (found.amount().compareTo(refund.getAmount()) < 0) {
            log.warn("Refund {}: {} pays only {}", refund.getId(), found.providerRefundId(), found.amount());
            repeatLater(refund, "Stripe has a refund over only " + found.amount());
        } else if (refund.getStatus() == RefundStatus.REFUSED) {
            alert(
                    refund,
                    "Stripe pays a refund that it had refused",
                    "The ticket is valid again, and the customer gets the money as " + found.providerRefundId() + ".");
        } else if (found.status() == GatewayStatus.SUCCEEDED) {
            finish(refund, found.providerRefundId());
        } else if (refund.isInProgress()) {
            refund.setStatus(RefundStatus.PENDING);
            refund.setProviderRefundId(found.providerRefundId());
            repeatLater(refund, "Stripe has not finished it");
        }
    }

    private void recordFailed(Refund refund, ProviderRefund found) {
        String providerRefundId = found.providerRefundId();
        boolean isNews = !refund.hasFailed(providerRefundId);
        if (isNews) {
            List<String> failed = new ArrayList<>(refund.getFailedProviderRefundIds());
            failed.add(providerRefundId);
            refund.setFailedProviderRefundIds(failed);
        }

        String reason = "Stripe could not pay out %s: %s"
                .formatted(providerRefundId, Objects.requireNonNullElse(found.failureReason(), "no reason given"));
        String current = refund.getProviderRefundId();
        boolean isCurrent =
                current == null ? refund.getId().equals(found.refundId()) : current.equals(providerRefundId);
        switch (refund.getStatus()) {
            case OPEN, PENDING -> {
                if (isCurrent) {
                    refuse(refund, reason);
                }
            }
            case SUCCEEDED -> {
                if (isCurrent) {
                    takeBackSuccess(refund, reason);
                }
            }
            case NEEDS_PERSON -> {
                if (isNews) {
                    alert(refund, "A refund by hand failed too", reason);
                }
            }
            case REFUSED -> {}
        }
    }

    private void finish(Refund refund, String providerRefundId) {
        if (refund.getStatus() == RefundStatus.SUCCEEDED) {
            return;
        }
        refund.setStatus(RefundStatus.SUCCEEDED);
        refund.setProviderRefundId(providerRefundId);
        refund.setLastError(null);
        refund.setFinishedAt(Instant.now());

        Payment payment = refund.getPayment();
        payment.setStatus(PaymentStatus.REFUNDED);
        payment.setProviderRefundId(providerRefundId);
        adminAuditLogService.logRefundCompleted(refund, providerRefundId);

        Booking booking = refund.getBooking();
        String email = userRepository.findEmailAlsoIfDeleted(booking.getUser().getId());
        Money amount = new Money(refund.getAmount(), refund.getCurrency());
        if (isSecondCharge(refund)) {
            eventPublisher.publishEvent(new SecondChargeRefundedEvent(booking.getId(), email, amount));
            return;
        }
        booking.transitionTo(BookingStatus.REFUNDED);
        seatOwnershipService.release(booking.getId());
        eventPublisher.publishEvent(
                new BookingRefundEvent(booking.getId(), email, amount, refund.getReason(), Instant.now()));
    }

    /** Its booking and seats belong to another payment, so nothing here may touch them. */
    private static boolean isSecondCharge(Refund refund) {
        return refund.getKind() == RefundKind.DUPLICATE_PAYMENT;
    }

    /** Stripe did not pay. A ticket becomes valid again; everybody else has no ticket for it, so we still owe it. */
    private void refuse(Refund refund, String reason) {
        if (refund.getKind() != RefundKind.ADMIN || showBeganDuring(refund)) {
            askForPerson(refund, reason);
            return;
        }
        refund.setStatus(RefundStatus.REFUSED);
        refund.setLastError(reason);
        refund.setFinishedAt(Instant.now());
        refund.getBooking().transitionTo(refund.getBookingStatusBefore());
        adminAuditLogService.logRefundFailed(refund, reason);
        alert(
                refund,
                "Refund refused, the ticket is valid again",
                reason + "\nDo not pay in Stripe's dashboard alone, because the ticket would stay valid. "
                        + "Ask for the refund here again, with a new key.");
    }

    /** The customer may have stayed at home, believing that the ticket was given back. */
    private static boolean showBeganDuring(Refund refund) {
        Instant start = refund.getBooking().getShowtime().getStartTime();
        return start.isAfter(refund.getCreatedAt()) && !start.isAfter(Instant.now());
    }

    /** The seat is free or sold again since, so the ticket cannot come back. Never touch seats here. */
    private void takeBackSuccess(Refund refund, String reason) {
        Payment payment = refund.getPayment();
        payment.setStatus(PaymentStatus.SUCCESS);
        payment.setProviderRefundId(null);
        refund.setFinishedAt(null);
        askForPerson(refund, reason);
    }

    private void askForPerson(Refund refund, String reason) {
        if (!isSecondCharge(refund)) {
            Booking booking = refund.getBooking();
            booking.transitionTo(
                    booking.getStatus() == BookingStatus.REFUND_INITIATED
                            ? BookingStatus.REFUND_FAILED
                            : BookingStatus.REFUND_REQUIRED_MANUAL);
        }
        refund.setStatus(RefundStatus.NEEDS_PERSON);
        refund.setLastError(reason);
        adminAuditLogService.logRefundFailed(refund, reason);
        alert(refund, "A customer is owed money, look at Stripe before you pay", reason);
    }

    private void repeatLater(Refund refund, String reason) {
        if (!refund.isInProgress()) {
            return;
        }
        postpone(refund, reason);
        if (!isOverdue(refund)) {
            return;
        }
        if (refund.getStatus() == RefundStatus.OPEN) {
            askForPerson(refund, "No clear answer in time. " + reason);
        } else {
            alertOnce(refund, "A refund is still not finished at Stripe", reason);
        }
    }

    private void postpone(Refund refund, String reason) {
        refund.setLastError(reason);
        refund.setNextAttemptAt(Instant.now().plus(pauseAfter(refund.getAttempts())));
    }

    /** With some chance in it, so that refunds which failed together do not all come back together. */
    private Duration pauseAfter(int attempts) {
        long doublings = 1L << Math.clamp(attempts - 1L, 0, MOST_DOUBLINGS);
        Duration pause = properties.firstPause().multipliedBy(doublings);
        Duration capped = pause.compareTo(properties.longestPause()) > 0 ? properties.longestPause() : pause;
        long spread =
                (long) (capped.toMillis() * SPREAD * ThreadLocalRandom.current().nextDouble());
        return capped.plusMillis(spread);
    }

    private boolean isOverdue(Refund refund) {
        return !Instant.now().isBefore(startOf(refund).plus(properties.alertAfter()));
    }

    /** A refund that waited because no server was running has not used up its time. */
    private static Instant startOf(Refund refund) {
        return Objects.requireNonNullElse(refund.getFirstSentAt(), refund.getCreatedAt());
    }

    private void alertOnce(Refund refund, String subject, String reason) {
        if (refund.getAlertedAt() == null) {
            alert(refund, subject, reason);
        }
    }

    private void alert(Refund refund, String subject, String reason) {
        refund.setAlertedAt(Instant.now());
        eventPublisher.publishEvent(new AdminAlertEvent(emailOfAdmin(refund), subject, """
                Booking: %s
                Refund: %s, %s %s
                Payment at Stripe: %s
                Reason: %s%s""".formatted(
                        refund.getBooking().getId(),
                        refund.getId(),
                        refund.getAmount(),
                        refund.getCurrency(),
                        refund.getPayment().getProviderTransactionId(),
                        reason,
                        isSecondCharge(refund) ? SECOND_CHARGE_HINT : "")));
    }

    private @Nullable String emailOfAdmin(Refund refund) {
        User admin = refund.getRequestedBy();
        return admin == null ? null : userRepository.findEmailAlsoIfDeleted(admin.getId());
    }
}
