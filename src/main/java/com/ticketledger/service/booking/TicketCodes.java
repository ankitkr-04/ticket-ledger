package com.ticketledger.service.booking;

import java.security.SecureRandom;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.repository.BookingSeatRepository;

import lombok.RequiredArgsConstructor;

/** Makes the codes that open the door of the cinema, one for each seat. Whoever has the code has the ticket. */
@Component
@RequiredArgsConstructor
public class TicketCodes {

    /** Without 0, O, 1, I and L, because people type a code by hand if the scanner fails. V27 has the same signs. */
    private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

    /** More than 128 random bits, so nobody can guess one. */
    private static final int LENGTH = 26;

    private static final SecureRandom RANDOM = new SecureRandom();

    private final BookingSeatRepository bookingSeatRepository;

    public static String newCode() {
        var code = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) {
            code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }

    /** The caller holds the lock on the booking, which has its seats. A seat that has a code already keeps it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void giveTo(UUID bookingId) {
        UUID[] seats = bookingSeatRepository.findOwnedSeatIds(bookingId).toArray(UUID[]::new);
        String[] codes =
                Stream.generate(TicketCodes::newCode).limit(seats.length).toArray(String[]::new);
        bookingSeatRepository.setTicketCodes(bookingId, seats, codes);
    }
}
