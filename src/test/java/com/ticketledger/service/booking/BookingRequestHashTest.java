package com.ticketledger.service.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.ticketledger.dto.CreateBookingRequest;

class BookingRequestHashTest {

    private static final UUID USER = new UUID(0, 10);
    private static final UUID SHOWTIME = new UUID(0, 11);
    private static final UUID SEAT_1 = new UUID(0, 1);
    private static final UUID SEAT_2 = new UUID(0, 2);

    /** A fixed value, because a retry can reach another server or arrive after a restart. */
    @Test
    void isTheSameInEveryJvm() {
        String hash =
                BookingCreationService.requestHash(new CreateBookingRequest(SHOWTIME, List.of(SEAT_2, SEAT_1)), USER);

        assertThat(hash).isEqualTo("e2325cb86d171597b934182c90123356828c273167b5b9639b36b9f37252e3c5");
    }

    @Test
    void differsForOtherSeats() {
        String both =
                BookingCreationService.requestHash(new CreateBookingRequest(SHOWTIME, List.of(SEAT_1, SEAT_2)), USER);
        String one = BookingCreationService.requestHash(new CreateBookingRequest(SHOWTIME, List.of(SEAT_1)), USER);

        assertThat(one).isNotEqualTo(both);
    }
}
