package com.ticketledger.service.booking;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.CinemaProperties;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.BookingSeat;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.dto.booking.CheckInResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

import lombok.RequiredArgsConstructor;

/** Lets people in at the door, once with each ticket. No answer, log line or error may contain the code. */
@Service
@RequiredArgsConstructor
public class CheckInService {

    private final BookingSeatRepository bookingSeatRepository;
    private final BookingRepository bookingRepository;
    private final ShowtimeRepository showtimeRepository;
    private final CinemaProperties cinemaProperties;

    /**
     * The lock on the booking lets an entry and a refund come one after the other, and the one on the show keeps it
     * from being cancelled in between.
     */
    @Transactional
    public CheckInResponse checkIn(UUID theaterId, String code, UUID adminId) {
        // A ticket for another cinema is as good as unknown, so nobody learns that it exists.
        UUID bookingId = bookingSeatRepository
                .findBookingIdOfTicket(code, theaterId)
                .orElseThrow(() -> new ApplicationException(ErrorCode.TICKET_NOT_FOUND));
        Booking booking = bookingRepository.findByIdWithLock(bookingId).orElseThrow();
        Showtime show = showtimeRepository
                .findByIdWithSharedLock(booking.getShowtime().getId())
                .orElseThrow();
        BookingSeat ticket = bookingSeatRepository.findTicketWithLock(code).orElseThrow();

        if (!booking.getStatus().isTicket() || show.isCancelled() || ticket.getReleasedAt() != null) {
            throw new ApplicationException(ErrorCode.NO_VALID_TICKET);
        }
        Instant firstEntry = ticket.getCheckedInAt();
        if (firstEntry != null) {
            throw new ApplicationException(
                    ErrorCode.ALREADY_CHECKED_IN,
                    Map.of("checkedInAt", firstEntry, "seat", ticket.getSeat().getName()));
        }
        Instant now = Instant.now();
        requireOpenDoor(show, now);
        ticket.setCheckedInAt(now);
        ticket.setCheckedInBy(adminId);
        return CheckInResponse.of(show, ticket.getSeat());
    }

    private void requireOpenDoor(Showtime show, Instant now) {
        Instant opensAt = show.getStartTime().minus(cinemaProperties.checkInOpens());
        Instant closesAt = show.getEndTime();
        if (now.isBefore(opensAt) || !now.isBefore(closesAt)) {
            throw new ApplicationException(ErrorCode.CHECK_IN_CLOSED, Map.of("opensAt", opensAt, "closesAt", closesAt));
        }
    }
}
