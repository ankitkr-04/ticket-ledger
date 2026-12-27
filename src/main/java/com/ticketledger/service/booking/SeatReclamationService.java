package com.ticketledger.service.booking;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.BookingSeat;
import com.ticketledger.domain.entity.Seat;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.enums.AdminLogStatus;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.SeatStatus;
import com.ticketledger.domain.event.BookingConfirmedEvent;
import com.ticketledger.domain.event.BookingRefundEvent;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.domain.repository.SeatRepository;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.AdminAuditLogService;

import lombok.RequiredArgsConstructor;

/** Gives the seats back to a customer whose payment arrived after the hold had run out. */
@Service
@RequiredArgsConstructor
public class SeatReclamationService {

    private final BookingSeatRepository bookingSeatRepository;
    private final SeatRepository seatRepository;
    private final BookingRepository bookingRepository;
    private final AdminAuditLogService adminAuditLogService;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional
    public void reclaimOrBumpSeats(UUID lateBookingId) {
        Booking payer = bookingRepository
                .findByIdWithLock(lateBookingId)
                .orElseThrow(() ->
                        new ApplicationException(ErrorCode.BOOKING_NOT_FOUND, Map.of("bookingId", lateBookingId)));

        List<UUID> seatIds = bookingSeatRepository.findSeatIdsByBookingId(lateBookingId);
        List<Seat> seats = seatRepository.findAllByIdInWithLock(seatIds);

        if (payer.getStatus() == BookingStatus.CONFIRMED) {
            return;
        }

        List<Booking> others = bookingSeatRepository.findOthersOccupying(seatIds, lateBookingId);
        others.forEach(other -> displace(other, payer));

        payer.transitionTo(BookingStatus.CONFIRMED);
        bookingRepository.save(payer);
        seats.forEach(seat -> seat.setStatus(SeatStatus.SOLD));
        seatRepository.saveAll(seats);

        eventPublisher.publishEvent(new BookingConfirmedEvent(
                payer.getId(), payer.getUser().getEmail(), priceOf(lateBookingId), Instant.now()));

        if (!others.isEmpty()) {
            adminAuditLogService.logSystemAction(
                    payer.getId(),
                    AdminLogAction.AUTO_RECLAMATION_CONFLICT,
                    AdminLogStatus.COMPLETED,
                    "Seats reclaimed by original payer after late payment verification, causing "
                            + others.size()
                            + " conflicting bookings to be cancelled.");
        }
    }

    private void displace(Booking other, Booking payer) {
        boolean hasPaid = other.getStatus() == BookingStatus.CONFIRMED;
        other.transitionTo(BookingStatus.SYSTEM_CANCELLED);
        other.setDisplacedByBookingId(payer.getId());
        other.setSystemCancellationReason("Seat reclaimed by original payer after late payment verification.");
        bookingRepository.save(other);

        // Somebody who only held the seats has nothing to get back yet. If they still pay, the webhook refunds them.
        if (hasPaid) {
            eventPublisher.publishEvent(new BookingRefundEvent(
                    other.getId(),
                    other.getUser().getEmail(),
                    BigDecimal.ZERO,
                    "Booking cancelled due to seat reclamation after late payment verification.",
                    Instant.now()));
        }
    }

    private BigDecimal priceOf(UUID bookingId) {
        return bookingSeatRepository.findByBookingId(bookingId).stream()
                .map(BookingSeat::getPriceAtBooking)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
