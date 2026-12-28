package com.ticketledger.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import java.util.stream.LongStream;

import jakarta.persistence.EntityManagerFactory;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.dto.BookingResponse;
import com.ticketledger.service.booking.BookingQueryService;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;

/** What a customer reads about a booking of their own. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class BookingReadIntegrationTest {

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private BookingQueryService queryService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Test
    void holdInItsExtraTimeIsStillHeldWithAnEndInThePast() {
        Ticket hold = bookings.opened(1);

        BookingResponse answer = read(hold);

        assertThat(answer.status()).isEqualTo(BookingStatus.HELD);
        assertThat(answer.expiresAt()).isBefore(Instant.now());
    }

    @Test
    void secondChargeIsNotShownAsThePaymentOfTheBooking() {
        Ticket ticket = bookings.ticket();
        jdbc.update(
                "INSERT INTO payments (id, booking_id, amount, currency, provider, status, attempt_number)"
                        + " VALUES (?, ?, 199.00, 'INR', 'STRIPE', 'REFUNDED', 2)",
                new UUID(0, 1),
                ticket.bookingId());

        BookingResponse answer = read(ticket);

        assertThat(answer.payment().paymentId()).isEqualTo(ticket.paymentId());
        assertThat(answer.payment().status()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(answer.total().amount()).isEqualByComparingTo(PaidBookings.AMOUNT);
    }

    @Test
    void moreSeatsNeedNoMoreQueries() {
        Ticket small = bookings.ticket();
        Ticket large = bookings.ticket();
        jdbc.update(
                "INSERT INTO booking_seats SELECT ?, id, 250, now(), NULL FROM seats WHERE seat_row = 'Z'",
                large.bookingId());

        long forOneSeat = queriesToRead(small, 1);
        long forFourSeats = queriesToRead(large, 4);

        assertThat(forFourSeats).isEqualTo(forOneSeat);
    }

    /** The lowest of several counts: Hibernate also counts the jobs that start together with the application. */
    private long queriesToRead(Ticket ticket, int seats) {
        Statistics statistics =
                entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        UUID customer = customerOf(ticket);
        statistics.setStatisticsEnabled(true);
        try {
            return LongStream.range(0, 5)
                    .map(reading -> {
                        statistics.clear();
                        assertThat(queryService
                                        .find(ticket.bookingId(), customer)
                                        .seats())
                                .hasSize(seats);
                        return statistics.getPrepareStatementCount();
                    })
                    .min()
                    .orElseThrow();
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    private BookingResponse read(Ticket ticket) {
        return queryService.find(ticket.bookingId(), customerOf(ticket));
    }

    private UUID customerOf(Ticket ticket) {
        return jdbc.queryForObject("SELECT user_id FROM bookings WHERE id = ?", UUID.class, ticket.bookingId());
    }
}
