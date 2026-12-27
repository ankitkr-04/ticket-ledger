package com.ticketledger.service.booking;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.BookingSeat;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Seat;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.enums.SeatStatus;
import com.ticketledger.domain.event.BookingRefundEvent;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.SeatRepository;
import com.ticketledger.dto.Money;
import com.ticketledger.dto.RefundResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.AdminAuditLogService;
import com.ticketledger.service.gateway.GatewayRefund;
import com.ticketledger.service.gateway.PaymentGateway;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class BookingRefundService {

    private final BookingRepository bookingRepository;
    private final PaymentRepository paymentRepository;
    private final SeatRepository seatRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final TransactionTemplate transactionTemplate;
    private final PaymentGateway paymentGateway;
    private final AdminAuditLogService adminAuditLogService;
    private final ApplicationEventPublisher eventPublisher;

    public RefundResponse processAdminRefund(UUID bookingId, String reason, UUID adminId, String idempotencyKey) {

        record RefundContext(Payment payment, UUID logId) {}

        RefundContext context = Objects.requireNonNull(transactionTemplate.execute(status -> {
            Booking booking = bookingRepository
                    .findByIdWithLock(bookingId)
                    .orElseThrow(() ->
                            new ApplicationException(ErrorCode.BOOKING_NOT_FOUND, Map.of("bookingId", bookingId)));

            if (booking.getStatus() != BookingStatus.CONFIRMED && booking.getStatus() != BookingStatus.COMPLETED) {
                throw new ApplicationException(ErrorCode.INVALID_REFUND_STATE, Map.of("status", booking.getStatus()));
            }

            booking.transitionTo(BookingStatus.REFUND_INITIATED);
            bookingRepository.save(booking);

            var log = adminAuditLogService.createRefundLog(bookingId, adminId, reason, idempotencyKey);

            Payment payment = paymentRepository
                    .findByBookingId(booking.getId())
                    .filter(p -> p.getStatus() == PaymentStatus.SUCCESS)
                    .orElseThrow(() ->
                            new ApplicationException(ErrorCode.PAYMENT_NOT_FOUND, Map.of("bookingId", bookingId)));

            return new RefundContext(payment, log.getId());
        }));

        GatewayRefund refund;
        try {
            refund = paymentGateway.refundPayment(
                    context.payment().requireProviderTransactionId(),
                    context.payment().getAmount(),
                    idempotencyKey);
        } catch (Exception e) {
            transactionTemplate.executeWithoutResult(status -> {
                Booking booking = bookingRepository.findByIdWithLock(bookingId).orElseThrow();
                booking.transitionTo(BookingStatus.CONFIRMED);
                bookingRepository.save(booking);

                adminAuditLogService.failLog(context.logId(), e.getMessage());
            });
            throw e;
        }

        transactionTemplate.executeWithoutResult(status -> {
            Booking booking = bookingRepository.findByIdWithLock(bookingId).orElseThrow();
            booking.transitionTo(BookingStatus.REFUNDED);
            bookingRepository.save(booking);

            List<BookingSeat> bookingSeats = bookingSeatRepository.findByBookingId(bookingId);
            bookingSeats.forEach(bs -> {
                Seat seat = bs.getSeat();
                seat.setStatus(SeatStatus.AVAILABLE);
                seatRepository.save(seat);
            });

            adminAuditLogService.completeLog(context.logId(), refund.providerRefundId());

            eventPublisher.publishEvent(new BookingRefundEvent(
                    booking.getId(), booking.getUser().getEmail(), refund.amount(), reason, Instant.now()));
        });

        return new RefundResponse(
                bookingId,
                refund.providerRefundId(),
                refund.status(),
                new Money(refund.amount(), context.payment().getCurrency()));
    }
}
