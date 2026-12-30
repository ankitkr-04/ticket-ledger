package com.ticketledger.service.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;

class BookingCancellationLimitTest {

    @Test
    void theLastMomentIsStillInTime() {
        Instant until = Instant.parse("2027-01-01T15:00:00Z");

        assertThat(BookingCancellationService.isTooLate(until, until.minusNanos(1)))
                .isFalse();
        assertThat(BookingCancellationService.isTooLate(until, until)).isFalse();
        assertThat(BookingCancellationService.isTooLate(until, until.plusNanos(1)))
                .isTrue();
    }
}
