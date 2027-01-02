package com.ticketledger.service.notification;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.ticketledger.domain.base.PlacedSeat;
import com.ticketledger.domain.entity.BookingSeat;
import com.ticketledger.domain.entity.Seat;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.BookingRepository.TicketShow;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.util.Texts;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** What, where and when, for the mail about a ticket. */
@Component
@RequiredArgsConstructor
@Slf4j
class TicketText {

    private static final DateTimeFormatter START =
            DateTimeFormatter.ofPattern("EEEE, d MMMM uuuu, HH:mm '('VV')'", Locale.ENGLISH);
    private static final DateTimeFormatter START_IN_UTC =
            DateTimeFormatter.ofPattern("EEEE, d MMMM uuuu, HH:mm 'UTC'", Locale.ENGLISH);

    private final BookingRepository bookingRepository;
    private final BookingSeatRepository bookingSeatRepository;

    /** Runs in the transaction that confirms the booking, so nothing that is written in the tables may make it fail. */
    String of(UUID bookingId) {
        TicketShow show = bookingRepository.findShowOfTicket(bookingId);
        String seats = bookingSeatRepository.findWithSeatAndType(List.of(bookingId)).stream()
                .map(BookingSeat::getSeat)
                .sorted(PlacedSeat.BY_NAME)
                .map(Seat::getName)
                .collect(Collectors.joining(", "));
        String address =
                show.address() == null || show.address().isBlank() ? "" : Texts.withoutLinks(show.address()) + ", ";
        return """
                Movie: %s
                Cinema: %s, %s%s
                Screen: %s
                Start: %s
                Seats: %s""".formatted(
                        Texts.withoutLinks(show.movie()),
                        Texts.withoutLinks(show.theater()),
                        address,
                        Texts.withoutLinks(show.city()),
                        Texts.withoutLinks(show.screen()),
                        localStart(show.startTime(), show.timeZone()),
                        seats);
    }

    private static String localStart(Instant start, String timeZone) {
        try {
            return START.format(start.atZone(ZoneId.of(timeZone)));
        } catch (DateTimeException e) {
            log.error("Java does not know the time zone {} of a theatre", timeZone, e);
            return START_IN_UTC.format(start.atZone(ZoneId.of("UTC")));
        }
    }
}
