package com.ticketledger.service.booking;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.enums.WebhookResult;
import com.ticketledger.domain.event.AdminAlertEvent;
import com.ticketledger.domain.event.BookingConfirmedEvent;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.Money;
import com.ticketledger.dto.PaymentWebhookRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.refund.RefundLedger;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class BookingPaymentService {

    private static final String NOT_ON_SALE =
            "The payment came after the hold had ended, and the showtime is not on sale.";
    private static final String CUSTOMER_IS_DELETED = "The customer's account is deleted.";

    private final PaymentRepository paymentRepository;
    private final BookingRepository bookingRepository;
    private final ShowtimeRepository showtimeRepository;
    private final UserRepository userRepository;
    private final SeatOwnershipService seatOwnershipService;
    private final RefundLedger refundLedger;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * For the webhook and for the job that asks the provider itself. Reads each row only after it is locked, so equal
     * messages at the same time wait and then find the work done.
     */
    @Transactional
    public WebhookResult processPaymentWebhook(PaymentWebhookRequest request) {
        Optional<Payment> found = paymentRepository.findByIdWithLock(request.paymentId());
        if (found.isEmpty()) {
            return reportUnknown(request);
        }
        Payment payment = found.get();

        // Paid or refunded already: the provider repeats messages, also days later. After FAILED the customer can try
        // again.
        if (payment.getStatus() != PaymentStatus.PENDING && payment.getStatus() != PaymentStatus.FAILED) {
            return WebhookResult.PROCESSED;
        }

        return switch (request.status()) {
            case SUCCESS -> recordSuccess(payment, request, Objects.requireNonNull(request.received()));
            case FAILED -> recordDecline(payment, request);
            default -> WebhookResult.IGNORED;
        };
    }

    private WebhookResult reportUnknown(PaymentWebhookRequest request) {
        log.warn("There is no payment {}, named by {}", request.paymentId(), request.providerTransactionId());
        Money received = request.received();
        if (received == null) {
            return WebhookResult.IGNORED;
        }
        eventPublisher.publishEvent(
                new AdminAlertEvent(null, "Somebody has paid, but we do not know this payment", """
                        Payment: %s, not in our database
                        Payment at the provider: %s over %s %s
                        Find out who has paid. If nobody gets a ticket for it, pay it back at the provider.""".formatted(
                        request.paymentId(), request.providerTransactionId(), received.amount(), received.currency())));
        return WebhookResult.NEEDS_PERSON;
    }

    /** The name at the provider is what the cleanup job needs to ask about a later success that never reached us. */
    private WebhookResult recordDecline(Payment payment, PaymentWebhookRequest request) {
        payment.setStatus(PaymentStatus.FAILED);
        if (payment.getProviderTransactionId() == null) {
            payment.setProviderTransactionId(request.providerTransactionId());
        }
        return WebhookResult.PROCESSED;
    }

    private WebhookResult recordSuccess(Payment payment, PaymentWebhookRequest request, Money received) {
        Booking booking = bookingRepository
                .findByIdWithLock(payment.getBooking().getId())
                .orElseThrow(() -> new ApplicationException(
                        ErrorCode.BOOKING_NOT_FOUND,
                        Map.of("bookingId", payment.getBooking().getId())));

        payment.setStatus(PaymentStatus.SUCCESS);
        payment.setProviderTransactionId(request.providerTransactionId());
        payment.setProviderCapturedAt(Instant.now());

        if (booking.getStatus() != BookingStatus.HELD && booking.getStatus() != BookingStatus.EXPIRED) {
            alertAboutState(booking, payment, received);
            return WebhookResult.NEEDS_PERSON;
        }
        if (!isWhatWeAskedFor(payment, received)) {
            endHold(booking);
            refundLedger.requestFromPerson(
                    booking,
                    payment,
                    received,
                    "We asked for %s %s and got %s %s."
                            .formatted(
                                    payment.getAmount(),
                                    payment.getCurrency(),
                                    received.amount(),
                                    received.currency()));
            return WebhookResult.NEEDS_PERSON;
        }
        if (isDeleted(booking.getUser())) {
            endHold(booking);
            refundLedger.requestForLatePayment(booking, payment, CUSTOMER_IS_DELETED);
        } else if (booking.getStatus() == BookingStatus.HELD) {
            handlePaymentOfHold(booking, payment);
        } else {
            handleLatePayment(booking, payment);
        }
        return WebhookResult.PROCESSED;
    }

    private static boolean isWhatWeAskedFor(Payment payment, Money received) {
        return received.amount().compareTo(payment.getAmount()) == 0
                && received.currency().equalsIgnoreCase(payment.getCurrency());
    }

    /** Never reads the user itself: Hibernate hides a deleted one and throws. */
    private boolean isDeleted(User customer) {
        return !userRepository.existsById(customer.getId());
    }

    private void alertAboutState(Booking booking, Payment payment, Money received) {
        eventPublisher.publishEvent(
                new AdminAlertEvent(null, "A payment came for a booking that does not wait for one", """
                        Booking: %s, %s
                        Payment: %s, at the provider %s over %s %s
                        Find out whether the customer has a ticket for this money. If not, pay it back at the provider.""".formatted(
                                booking.getId(),
                                booking.getStatus(),
                                payment.getId(),
                                payment.getProviderTransactionId(),
                                received.amount(),
                                received.currency())));
    }

    private void endHold(Booking booking) {
        if (booking.getStatus() == BookingStatus.HELD) {
            booking.transitionTo(BookingStatus.EXPIRED);
            seatOwnershipService.release(booking.getId());
        }
    }

    private void handlePaymentOfHold(Booking booking, Payment payment) {
        Instant heldUntil = booking.getLockedUntil();
        boolean isLate = heldUntil != null && heldUntil.isBefore(Instant.now());

        // Without a lock on the showtime: pausing takes that lock first and then waits for this booking. It cannot be
        // paused either, because a pause would have ended the hold.
        if (isLate
                && !isOnSale(showtimeRepository.findById(booking.getShowtime().getId()))) {
            endHold(booking);
            refundLedger.requestForLatePayment(booking, payment, NOT_ON_SALE);
        } else {
            confirmBooking(booking, payment);
        }
    }

    private static boolean isOnSale(Optional<Showtime> showtime) {
        return showtime.map(Showtime::isBookable).orElse(false);
    }

    /**
     * The hold was over, so whoever has a seat now keeps it, also if they are still paying. The late customer gets
     * all seats back or the money.
     */
    private void handleLatePayment(Booking booking, Payment payment) {
        if (!isOnSale(
                showtimeRepository.findByIdWithSharedLock(booking.getShowtime().getId()))) {
            refundLedger.requestForLatePayment(booking, payment, NOT_ON_SALE);
        } else if (seatOwnershipService.takeBack(booking.getId())) {
            confirmBooking(booking, payment);
        } else {
            refundLedger.requestForLatePayment(
                    booking, payment, "The payment came after the hold had ended, and a seat is taken.");
        }
    }

    private void confirmBooking(Booking booking, Payment payment) {
        booking.transitionTo(BookingStatus.CONFIRMED);
        bookingRepository.save(booking);

        seatOwnershipService.markSold(booking.getId());

        eventPublisher.publishEvent(new BookingConfirmedEvent(
                booking.getId(),
                userRepository.findEmailAlsoIfDeleted(booking.getUser().getId()),
                new Money(payment.getAmount(), payment.getCurrency()),
                Instant.now()));
    }
}
