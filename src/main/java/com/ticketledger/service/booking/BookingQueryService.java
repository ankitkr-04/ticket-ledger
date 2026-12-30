package com.ticketledger.service.booking;

import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.dto.BookingResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class BookingQueryService {

    private final BookingRepository bookingRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final PaymentRepository paymentRepository;

    /** All queries see the same moment, so the answer never shows a paid payment next to a booking that is held. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BookingResponse find(UUID bookingId, UUID customerId) {
        Booking booking = bookingRepository
                .findByIdAndUserId(bookingId, customerId)
                .orElseThrow(
                        () -> new ApplicationException(ErrorCode.BOOKING_NOT_FOUND, Map.of("bookingId", bookingId)));
        return BookingResponse.fromEntity(
                booking,
                bookingSeatRepository.findWithSeatAndType(bookingId),
                paymentRepository.findOpenedByUs(bookingId).orElseThrow());
    }
}
