package com.ticketledger.service.payment;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.PaymentProperties;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.domain.enums.WebhookResult;
import com.ticketledger.domain.event.AdminAlertEvent;
import com.ticketledger.domain.event.BookingConfirmedEvent;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.common.Money;
import com.ticketledger.dto.payment.PaymentWebhookRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.booking.SeatOwnershipService;
import com.ticketledger.service.booking.TicketCodes;
import com.ticketledger.service.gateway.ProviderAttempt;
import com.ticketledger.service.gateway.ProviderPayment;
import com.ticketledger.service.refund.RefundLedger;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class BookingPaymentService {

    private static final String NOT_ON_SALE =
            "The payment came after the hold had ended, and the showtime is not on sale.";
    private static final String SHOW_IS_CANCELLED = "The payment came after the cinema had cancelled the show.";
    private static final String SECOND_CHARGE = "The customer was charged a second time for the same booking.";
    private static final String CUSTOMER_IS_DELETED = "The customer's account is deleted.";
    private static final String CUSTOMER_HAS_CANCELLED =
            "The payment came after the customer had cancelled the booking.";

    /** Nobody has paid for them yet. In every other state a payment is a surprise that a person has to look at. */
    private static final Set<BookingStatus> UNPAID =
            Set.of(BookingStatus.HELD, BookingStatus.EXPIRED, BookingStatus.CANCELLED);

    private final PaymentRepository paymentRepository;
    private final BookingRepository bookingRepository;
    private final ShowtimeRepository showtimeRepository;
    private final UserRepository userRepository;
    private final SeatOwnershipService seatOwnershipService;
    private final TicketCodes ticketCodes;
    private final RefundLedger refundLedger;
    private final PaymentAttemptService attemptService;
    private final PaymentProperties properties;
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
        if (isAboutAnotherPayment(payment, request)) {
            return recordOther(payment, request);
        }
        attemptService.record(payment, request.provider(), request.attempt());

        // Paid or refunded already: the provider repeats messages, also days later.
        if (!payment.isUnpaid()) {
            return WebhookResult.PROCESSED;
        }

        return switch (request.status()) {
            case SUCCESS -> recordSuccess(payment, request, Objects.requireNonNull(request.received()));
            case FAILED -> recordDecline(payment, request);
            default -> WebhookResult.IGNORED;
        };
    }

    /**
     * For the jobs and for opening a payment again: what the provider has answered instead of sent. Changes nothing
     * about the booking unless the customer has paid.
     */
    @Transactional
    public void recordAnswer(UUID paymentId, String providerTransactionId, ProviderPayment answer) {
        Payment payment = paymentRepository.findByIdWithLock(paymentId).orElseThrow();
        if (answer.state() == ProviderPaymentState.PAID) {
            processPaymentWebhook(new PaymentWebhookRequest(
                    paymentId,
                    PaymentStatus.SUCCESS,
                    payment.getProvider(),
                    providerTransactionId,
                    answer.received(),
                    answer.latestAttempt()));
            return;
        }
        attemptService.record(payment, payment.getProvider(), answer.latestAttempt());
        if (answer.state() == ProviderPaymentState.CLOSED) {
            if (payment.getClosedAt() == null) {
                payment.setClosedAt(Instant.now());
            }
        } else if (payment.getBooking().getStatus() != BookingStatus.HELD) {
            payment.setNextCheckAt(Instant.now().plus(pauseUntilNextCheck(payment)));
        }
    }

    /** For a payment whose answer could not be saved. */
    @Transactional
    public void postponeQuestion(UUID paymentId) {
        Payment payment = paymentRepository.findByIdWithLock(paymentId).orElseThrow();
        payment.setNextCheckAt(Instant.now().plus(pauseUntilNextCheck(payment)));
    }

    /** As long as the hold is over already, so that the time between two questions doubles. */
    private Duration pauseUntilNextCheck(Payment payment) {
        PaymentProperties.FollowUp followUp = properties.followUp();
        Instant heldUntil = payment.getBooking().getLockedUntil();
        Duration sinceHold = heldUntil == null ? Duration.ZERO : Duration.between(heldUntil, Instant.now());
        if (sinceHold.compareTo(followUp.firstPause()) < 0) {
            return followUp.firstPause();
        }
        return sinceHold.compareTo(followUp.longestPause()) > 0 ? followUp.longestPause() : sinceHold;
    }

    private static boolean isAboutAnotherPayment(Payment payment, PaymentWebhookRequest request) {
        String ours = payment.getProviderTransactionId();
        return payment.getProvider() != request.provider()
                || (ours != null && !ours.equals(request.providerTransactionId()));
    }

    /**
     * About a payment that carries our ID, but is not the one that we opened. If the customer has paid it, they were
     * charged for something that we did not ask for, so it goes back without touching the booking.
     */
    private WebhookResult recordOther(Payment opened, PaymentWebhookRequest request) {
        if (request.status() != PaymentStatus.SUCCESS) {
            attemptService.record(opened, request.provider(), request.attempt());
            return WebhookResult.PROCESSED;
        }
        Booking booking = lockBookingOf(opened);
        if (paymentRepository.existsByProviderAndProviderTransactionId(
                request.provider(), request.providerTransactionId())) {
            return WebhookResult.PROCESSED;
        }
        log.warn("Booking {} was charged a second time: {}", booking.getId(), request.providerTransactionId());
        Money received = Objects.requireNonNull(request.received());
        Payment secondCharge = new Payment();
        secondCharge.setBooking(booking);
        secondCharge.setAmount(received.amount());
        secondCharge.setCurrency(received.currency());
        secondCharge.setProvider(request.provider());
        secondCharge.setProviderTransactionId(request.providerTransactionId());
        secondCharge.setAttemptNumber(paymentRepository.findHighestAttemptNumber(booking.getId()) + 1);
        markPaid(secondCharge, request.attempt());
        paymentRepository.save(secondCharge);
        attemptService.record(secondCharge, request.provider(), request.attempt());
        refundLedger.requestForSecondCharge(booking, secondCharge, SECOND_CHARGE);
        return WebhookResult.PROCESSED;
    }

    private static void markPaid(Payment payment, @Nullable ProviderAttempt attempt) {
        payment.setStatus(PaymentStatus.SUCCESS);
        if (attempt != null) {
            payment.setMethod(attempt.method());
            payment.setProviderCapturedAt(attempt.occurredAt());
        }
    }

    private Booking lockBookingOf(Payment payment) {
        UUID bookingId = payment.getBooking().getId();
        return bookingRepository
                .findByIdWithLock(bookingId)
                .orElseThrow(
                        () -> new ApplicationException(ErrorCode.BOOKING_NOT_FOUND, Map.of("bookingId", bookingId)));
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
        Booking booking = lockBookingOf(payment);

        markPaid(payment, request.attempt());
        payment.setProviderTransactionId(request.providerTransactionId());

        if (!UNPAID.contains(booking.getStatus())) {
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
        } else if (booking.getStatus() == BookingStatus.CANCELLED) {
            refundLedger.requestForLatePayment(booking, payment, CUSTOMER_HAS_CANCELLED);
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

    /**
     * Never reads the user itself: Hibernate hides a deleted one and throws. With a lock, because somebody who deletes
     * the account at this moment has not seen the ticket yet.
     */
    private boolean isDeleted(User customer) {
        userRepository.lockAgainstDeleting(customer.getId());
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
        // paused, because a pause would have ended the hold. It can be cancelled: if that is saved after we have
        // looked, the job finds a ticket and pays it back.
        Optional<Showtime> showtime =
                showtimeRepository.findById(booking.getShowtime().getId());
        if (showtime.map(Showtime::isCancelled).orElse(false)) {
            endHold(booking);
            refundLedger.requestForLatePayment(booking, payment, SHOW_IS_CANCELLED);
        } else if (isLate && !isOnSale(showtime)) {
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
        ticketCodes.giveTo(booking.getId());

        eventPublisher.publishEvent(new BookingConfirmedEvent(
                booking.getId(),
                userRepository.findEmailAlsoIfDeleted(booking.getUser().getId()),
                new Money(payment.getAmount(), payment.getCurrency()),
                Instant.now()));
    }
}
