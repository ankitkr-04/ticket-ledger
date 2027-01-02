package com.ticketledger.service.booking;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Refund;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.dto.common.Money;
import com.ticketledger.dto.refund.RefundResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.context.IdempotencyService;
import com.ticketledger.service.refund.RefundLedger;
import com.ticketledger.service.refund.RefundProcessor;
import com.ticketledger.util.CryptoUtil;

import lombok.RequiredArgsConstructor;

/** Refunds that an admin asks for. The request tries Stripe once; after that the refund goes on without it. */
@Service
@RequiredArgsConstructor
public class BookingRefundService {

    private final BookingRepository bookingRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final TransactionTemplate transactionTemplate;
    private final IdempotencyService idempotencyService;
    private final RefundLedger refundLedger;
    private final RefundProcessor refundProcessor;

    private record Request(UUID refundId, boolean isRepeat) {}

    /** Which warnings the admin has read. */
    public record Understood(boolean anyWarning, boolean somebodyIsInside) {}

    public RefundResponse refund(
            UUID bookingId, String reason, Understood understood, UUID adminId, UUID idempotencyKey) {
        Request request = Objects.requireNonNull(
                transactionTemplate.execute(status -> request(bookingId, reason, understood, adminId, idempotencyKey)));
        if (!request.isRepeat()) {
            refundProcessor.process(request.refundId());
        }
        return answer(bookingId, request.refundId());
    }

    private Request request(UUID bookingId, String reason, Understood understood, UUID adminId, UUID idempotencyKey) {
        // Equal requests at the same time wait here for each other. The result is not needed: the refund itself says
        // whether this is a repeat, also after the key was deleted. "understood" does not change what is asked for.
        String requestHash =
                CryptoUtil.sha256(String.join("|", "refund", adminId.toString(), bookingId.toString(), reason));
        idempotencyService.lock(idempotencyKey, adminId, requestHash);

        List<Payment> payments = paymentRepository.lockAllOfBooking(bookingId);
        Booking booking = bookingRepository
                .findByIdWithLock(bookingId)
                .orElseThrow(
                        () -> new ApplicationException(ErrorCode.BOOKING_NOT_FOUND, Map.of("bookingId", bookingId)));

        Optional<Refund> earlier = refundRepository.findByRequestKey(idempotencyKey);
        if (earlier.isPresent()) {
            requireSameRequest(earlier.get(), bookingId, reason, adminId);
            return new Request(earlier.get().getId(), true);
        }

        if (!booking.getStatus().isTicket()) {
            throw new ApplicationException(ErrorCode.INVALID_REFUND_STATE, Map.of("status", booking.getStatus()));
        }
        Payment payment = payments.stream()
                .filter(candidate -> candidate.getAttemptNumber() == Payment.OPENED_BY_US)
                .filter(candidate -> candidate.getStatus() == PaymentStatus.SUCCESS)
                .findFirst()
                .orElseThrow(
                        () -> new ApplicationException(ErrorCode.PAYMENT_NOT_FOUND, Map.of("bookingId", bookingId)));
        requireWarningsUnderstood(booking, understood);

        return new Request(refundLedger.requestByAdmin(booking, payment, reason, adminId, idempotencyKey), false);
    }

    /**
     * The customer may have seen the film and would get the money all the same. That somebody is inside needs a yes of
     * its own: this can become true after the admin has read one of the other warnings.
     */
    private void requireWarningsUnderstood(Booking booking, Understood understood) {
        boolean knowsOfEntry = understood.anyWarning() && understood.somebodyIsInside();
        if (!knowsOfEntry && bookingSeatRepository.existsCheckedIn(booking.getId())) {
            throw warning(
                    "Somebody has already come in with a ticket of this booking. To pay the money back all the same,"
                            + " also send \"understoodCheckIn\": true.");
        }
        if (understood.anyWarning()) {
            return;
        }
        if (booking.getStatus() == BookingStatus.COMPLETED) {
            throw warning("The booking is completed, so the customer has probably seen the show.");
        }
        if (booking.getShowtime().hasStarted()) {
            throw warning("The show has begun, so the customer may be watching it or has seen it.");
        }
    }

    private static ApplicationException warning(String text) {
        return new ApplicationException(ErrorCode.WARNING_NOT_CONFIRMED, Map.of("warning", text));
    }

    private static void requireSameRequest(Refund earlier, UUID bookingId, String reason, UUID adminId) {
        boolean isSame = earlier.getBooking().getId().equals(bookingId)
                && earlier.getReason().equals(reason)
                && earlier.getRequestedBy() != null
                && earlier.getRequestedBy().getId().equals(adminId);
        if (!isSame) {
            throw new ApplicationException(ErrorCode.IDEMPOTENCY_CONFLICT);
        }
    }

    /** Says how the refund stands now, whoever has worked on it. */
    private RefundResponse answer(UUID bookingId, UUID refundId) {
        Refund refund = refundRepository.findById(refundId).orElseThrow();
        RefundResponse.Status status = switch (refund.getStatus()) {
            case OPEN, PENDING -> RefundResponse.Status.IN_PROGRESS;
            case SUCCEEDED -> RefundResponse.Status.SUCCEEDED;
            case NEEDS_PERSON -> RefundResponse.Status.NEEDS_PERSON;
            case REFUSED -> throw new ApplicationException(ErrorCode.PAYMENT_GATEWAY_PERMANENT_ERROR);
        };
        return new RefundResponse(bookingId, refundId, status, new Money(refund.getAmount(), refund.getCurrency()));
    }
}
