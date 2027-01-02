package com.ticketledger.domain.base;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.SecurityEvent;

class NewIdTest {

    /** Many of them in the same millisecond. Compared as text, because PostgreSQL orders them like that. */
    @Test
    void laterRowsHaveHigherIds() {
        List<String> bookings = Stream.generate(() -> new Booking().getId().toString())
                .limit(2000)
                .toList();
        List<String> events = Stream.generate(() -> new SecurityEvent().getId().toString())
                .limit(2000)
                .toList();

        assertThat(bookings).isSorted().doesNotHaveDuplicates();
        assertThat(events).isSorted().doesNotHaveDuplicates();
    }
}
