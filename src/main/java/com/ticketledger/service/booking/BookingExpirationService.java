package com.ticketledger.service.booking;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.PaymentRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class BookingExpirationService {

    private final BookingRepository bookingRepository;
    private final SeatOwnershipService seatOwnershipService;
    private final PaymentRepository paymentRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void expireBooking(UUID bookingId) {
        List<Payment> payments = paymentRepository.lockAllOfBooking(bookingId);
        var bookingOpt = bookingRepository.findByIdWithLock(bookingId);
        if (bookingOpt.isEmpty()) {
            return;
        }

        Booking booking = bookingOpt.get();

        Instant heldUntil = booking.getLockedUntil();
        if (booking.getStatus() != BookingStatus.HELD || heldUntil == null || heldUntil.isAfter(Instant.now())) {
            return;
        }

        booking.transitionTo(BookingStatus.EXPIRED);
        bookingRepository.save(booking);

        seatOwnershipService.release(bookingId);

        payments.stream()
                .filter(payment -> payment.getStatus() == PaymentStatus.PENDING)
                .forEach(payment -> payment.setStatus(PaymentStatus.FAILED));
    }
}
