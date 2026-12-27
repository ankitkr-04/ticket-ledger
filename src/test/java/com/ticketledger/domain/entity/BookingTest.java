package com.ticketledger.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.ticketledger.domain.enums.BookingStatus;

class BookingTest {

    @Test
    void eachStepRecordsItsTime() {
        Booking booking = new Booking();

        booking.transitionTo(BookingStatus.CONFIRMED);
        assertThat(booking.getConfirmedAt()).isNotNull();
        assertThat(booking.getCompletedAt()).isNull();

        booking.transitionTo(BookingStatus.CANCELLED);
        assertThat(booking.getCancelledAt()).isNotNull();
    }

    @Test
    void refusedRefundKeepsTheOldTimes() {
        Booking booking = new Booking();
        booking.transitionTo(BookingStatus.CONFIRMED);
        booking.transitionTo(BookingStatus.COMPLETED);
        Instant completed = Instant.parse("2026-01-01T00:00:00Z");
        booking.setCompletedAt(completed);

        booking.transitionTo(BookingStatus.REFUND_INITIATED);
        booking.transitionTo(BookingStatus.COMPLETED);

        assertThat(booking.getCompletedAt()).isEqualTo(completed);
    }
}
