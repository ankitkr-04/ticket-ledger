package com.ticketledger.service.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.ticketledger.dto.booking.CreateBookingRequest;
import com.ticketledger.dto.booking.CreateBookingRequest.Expected;
import com.ticketledger.dto.common.Money;

class BookingRequestHashTest {

    private static final UUID USER = new UUID(0, 10);
    private static final UUID SHOWTIME = new UUID(0, 11);
    private static final Instant START = Instant.parse("2027-01-10T13:00:00Z");

    /** A fixed value, because a retry can reach another server or arrive after a restart. */
    @Test
    void isTheSameInEveryJvm() {
        assertThat(hash("500.00", "INR", START, "F2", "F12"))
                .isEqualTo("1f152db64f5c1f800b1be4ca29dd1c77c4f597e7a453bece42ba077b8ad9ac22")
                .isEqualTo(hash("500", "INR", START, "F12", "F2"));
    }

    @Test
    void differsForEachField() {
        String hash = hash("500.00", "INR", START, "F2", "F12");

        assertThat(hash("500.00", "INR", START, "F2")).isNotEqualTo(hash);
        assertThat(hash("500.01", "INR", START, "F2", "F12")).isNotEqualTo(hash);
        assertThat(hash("500.00", "USD", START, "F2", "F12")).isNotEqualTo(hash);
        assertThat(hash("500.00", "INR", START.plusSeconds(1), "F2", "F12")).isNotEqualTo(hash);
    }

    /** Written out it would have a gigabyte. */
    @Test
    void amountWithAHugeExponentCostsNothing() {
        assertThat(hash("1E+999999999", "INR", START, "F2")).hasSize(64);
    }

    private static String hash(String total, String currency, Instant start, String... seats) {
        var expected = new Expected(new Money(new BigDecimal(total), currency), start);
        return BookingCreationService.requestHash(new CreateBookingRequest(SHOWTIME, List.of(seats), expected), USER);
    }
}
