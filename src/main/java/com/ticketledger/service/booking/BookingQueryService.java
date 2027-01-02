package com.ticketledger.service.booking;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.CinemaProperties;
import com.ticketledger.domain.base.PlacedSeat;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.BookingSeat;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Refund;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.dto.booking.BookingResponse;
import com.ticketledger.dto.booking.TicketResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.util.Pages;

import lombok.RequiredArgsConstructor;

/** All queries of an answer see the same moment, so it never shows a paid payment next to a booking that is held. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class BookingQueryService {

    private final BookingSeatRepository bookingSeatRepository;
    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final CinemaProperties cinemaProperties;

    public BookingResponse find(UUID bookingId, UUID customerId) {
        Payment payment = paymentOf(bookingId, customerId);
        return responsesTo(List.of(payment)).apply(payment);
    }

    /** One for each seat, all at once. The only place that gives the codes away. */
    public ListResponse<TicketResponse> findTickets(UUID bookingId, UUID customerId) {
        Booking booking = paymentOf(bookingId, customerId).getBooking();
        if (!booking.getStatus().isTicket() || booking.getShowtime().isCancelled()) {
            throw new ApplicationException(ErrorCode.NO_VALID_TICKET);
        }
        List<TicketResponse> tickets = bookingSeatRepository.findWithSeatAndType(List.of(bookingId)).stream()
                .filter(seat -> seat.getReleasedAt() == null)
                .sorted(Comparator.comparing(BookingSeat::getSeat, PlacedSeat.BY_NAME))
                .map(seat -> new TicketResponse(seat.getSeat().getName(), Objects.requireNonNull(seat.getTicketCode())))
                .toList();
        return new ListResponse<>(tickets, null);
    }

    private Payment paymentOf(UUID bookingId, UUID customerId) {
        return paymentRepository
                .findWithBookingOf(customerId, bookingId)
                .orElseThrow(
                        () -> new ApplicationException(ErrorCode.BOOKING_NOT_FOUND, Map.of("bookingId", bookingId)));
    }

    /** The newest booking first. */
    public ListResponse<BookingResponse> list(UUID customerId, @Nullable UUID cursor) {
        List<Payment> found = paymentRepository.findPageWithBookingsOf(customerId, Pages.before(cursor), Pages.LIMIT);
        return Pages.answer(found, BookingQueryService::bookingIdOf, responsesTo(found));
    }

    private Function<Payment, BookingResponse> responsesTo(Collection<Payment> payments) {
        List<UUID> bookingIds =
                payments.stream().map(BookingQueryService::bookingIdOf).toList();
        Map<UUID, List<BookingSeat>> seats = bookingSeatRepository.findWithSeatAndType(bookingIds).stream()
                .collect(Collectors.groupingBy(seat -> seat.getId().getBookingId()));
        Map<UUID, Refund> refunds = refundRepository.findInsteadOfTickets(bookingIds).stream()
                .collect(Collectors.toMap(refund -> refund.getBooking().getId(), Function.identity()));
        return payment -> {
            UUID bookingId = bookingIdOf(payment);
            return BookingResponse.of(
                    payment,
                    seats.getOrDefault(bookingId, List.of()),
                    refunds.get(bookingId),
                    cinemaProperties.cancellableUntil(payment.getBooking().getShowtime()));
        };
    }

    private static UUID bookingIdOf(Payment payment) {
        return payment.getBooking().getId();
    }
}
