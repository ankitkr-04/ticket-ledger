package com.ticketledger.service.report;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.base.PlacedSeat;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.BookingSeat;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.PaymentAttempt;
import com.ticketledger.domain.entity.Refund;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.domain.repository.PaymentAttemptRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.booking.AdminBookingResponse;
import com.ticketledger.dto.booking.AdminBookingResponse.AdminPaymentDetails;
import com.ticketledger.dto.booking.AdminBookingResponse.PaymentTry;
import com.ticketledger.dto.booking.BookingListItem;
import com.ticketledger.dto.booking.SeatDetails;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.common.Money;
import com.ticketledger.dto.show.ShowSummary;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.util.Pages;

import lombok.RequiredArgsConstructor;

/** Bookings as the admins of a cinema see them. Only reads. The caller has checked the right. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class BookingReports {

    private final PaymentRepository paymentRepository;
    private final PaymentAttemptRepository attemptRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final RefundRepository refundRepository;
    private final UserRepository userRepository;

    /**
     * The newest first.
     *
     * @param status null for all
     */
    public ListResponse<BookingListItem> ofShowtime(
            UUID showtimeId, @Nullable BookingStatus status, @Nullable UUID cursor) {
        Set<BookingStatus> statuses = status == null ? EnumSet.allOf(BookingStatus.class) : EnumSet.of(status);
        List<Payment> found = paymentRepository.findPageWithBookingsOfShowtime(
                showtimeId, statuses, Pages.before(cursor), Pages.LIMIT);
        Map<UUID, List<BookingSeat>> seats =
                bookingSeatRepository
                        .findWithSeatAndType(found.stream()
                                .map(payment -> payment.getBooking().getId())
                                .toList())
                        .stream()
                        .collect(Collectors.groupingBy(seat -> seat.getId().getBookingId()));
        People people = People.find(
                userRepository,
                found.stream()
                        .map(payment -> payment.getBooking().getUser().getId())
                        .toList());
        return Pages.answer(found, payment -> payment.getBooking().getId(), payment -> {
            Booking booking = payment.getBooking();
            return new BookingListItem(
                    booking.getId(),
                    booking.getStatus(),
                    booking.getCreatedAt(),
                    people.customerName(booking.getUser().getId()),
                    byName(seats.getOrDefault(booking.getId(), List.of()))
                            .map(seat -> seat.getSeat().getName())
                            .toList(),
                    new Money(payment.getAmount(), payment.getCurrency()),
                    payment.getStatus());
        });
    }

    public AdminBookingResponse find(UUID bookingId) {
        Payment payment = paymentRepository
                .findWithBooking(bookingId)
                .orElseThrow(
                        () -> new ApplicationException(ErrorCode.BOOKING_NOT_FOUND, Map.of("bookingId", bookingId)));
        Booking booking = payment.getBooking();
        List<Refund> refunds = refundRepository.findAllOfBooking(bookingId);
        UUID customerId = booking.getUser().getId();
        People people = People.find(
                userRepository,
                Stream.concat(Stream.of(customerId), refunds.stream().flatMap(RefundReports::actorsOf))
                        .toList());
        String currency = payment.getCurrency();
        return new AdminBookingResponse(
                booking.getId(),
                booking.getStatus(),
                booking.getCreatedAt(),
                booking.getLockedUntil(),
                booking.getConfirmedAt(),
                booking.getCancelledAt(),
                people.customer(customerId),
                ShowSummary.fromEntity(booking.getShowtime()),
                byName(bookingSeatRepository.findWithSeatAndType(List.of(bookingId)))
                        .map(seat -> new SeatDetails(
                                seat.getSeat().getName(),
                                seat.getSeat().getSeatType().getName(),
                                new Money(seat.getPriceAtBooking(), currency)))
                        .toList(),
                new Money(payment.getAmount(), currency),
                new AdminPaymentDetails(
                        payment.getId(),
                        payment.getProvider(),
                        payment.getStatus(),
                        payment.getMethod(),
                        payment.getProviderCapturedAt(),
                        attemptRepository.findOfPayment(payment.getId()).stream()
                                .map(BookingReports::paymentTry)
                                .toList()),
                refunds.stream()
                        .map(refund -> RefundReports.details(refund, people, false))
                        .toList());
    }

    private static Stream<BookingSeat> byName(List<BookingSeat> seats) {
        return seats.stream().sorted(Comparator.comparing(BookingSeat::getSeat, PlacedSeat.BY_NAME));
    }

    private static PaymentTry paymentTry(PaymentAttempt attempt) {
        return new PaymentTry(
                attempt.getResult(),
                attempt.getMethod(),
                attempt.getFailureCode(),
                attempt.getFault(),
                attempt.getOccurredAt());
    }
}
