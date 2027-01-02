package com.ticketledger.integration.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import java.util.stream.LongStream;

import jakarta.persistence.EntityManagerFactory;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.dto.booking.BookingResponse;
import com.ticketledger.dto.booking.BookingResponse.RefundDetails;
import com.ticketledger.dto.common.ListResponse;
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

    @ParameterizedTest
    @CsvSource({
        "OPEN, ADMIN, REFUND_INITIATED, RUNNING",
        "PENDING, ADMIN, REFUND_INITIATED, RUNNING",
        "NEEDS_PERSON, LATE_PAYMENT, REFUND_REQUIRED_MANUAL, RUNNING",
        "SUCCEEDED, LATE_PAYMENT, REFUNDED, PAID_BACK",
        "REFUSED, ADMIN, CONFIRMED, ",
        "SUCCEEDED, DUPLICATE_PAYMENT, CONFIRMED, "
    })
    void refundIsShownOnlyIfItComesInsteadOfTheTicket(String status, String kind, String booking, String shown) {
        Ticket ticket = bookings.ticket();
        jdbc.update("UPDATE bookings SET status = ?::booking_status WHERE id = ?", booking, ticket.bookingId());
        jdbc.update("""
                INSERT INTO refunds (theater_id, booking_id, payment_id, amount, currency, kind, reason, booking_status_before,
                                     status, provider_idempotency_key, next_attempt_at, finished_at)
                VALUES ((SELECT c.theater_id FROM bookings b JOIN showtimes s ON s.id = b.showtime_id
                         JOIN screens c ON c.id = s.screen_id WHERE b.id = ?), ?, ?, 199.00, 'INR', ?, 'Internal reason', 'CONFIRMED', ?, 'key-1', now(),
                        CASE WHEN ? IN ('SUCCEEDED', 'REFUSED') THEN now() END)
                """, ticket.bookingId(), ticket.bookingId(), ticket.paymentId(), kind, status, status);

        RefundDetails refund = read(ticket).refund();

        if (shown == null) {
            assertThat(refund).isNull();
            return;
        }
        assertThat(refund.status()).hasToString(shown);
        assertThat(refund.amount().amount()).isEqualByComparingTo("199.00");
        assertThat(refund.paidBackAt() != null).isEqualTo(shown.equals("PAID_BACK"));
    }

    @Test
    void ownBookingsAreListedNewestFirstInPages() {
        Ticket ticket = bookings.ticket();
        bookings.ticket();
        UUID customer = customerOf(ticket);
        jdbc.update("""
                WITH old AS (
                    INSERT INTO bookings (id, user_id, showtime_id, status)
                    SELECT ('00000000-0000-7000-8000-' || lpad(n::text, 12, '0'))::uuid, ?, ?, 'EXPIRED'
                    FROM generate_series(1, 100) n
                    RETURNING id)
                INSERT INTO payments (booking_id, amount, currency, provider, status)
                SELECT id, 250, 'INR', 'STRIPE', 'FAILED' FROM old
                """, customer, PaidBookings.SHOWTIME);

        ListResponse<BookingResponse> page = queryService.list(customer, null);
        ListResponse<BookingResponse> rest = queryService.list(customer, UUID.fromString(page.nextCursor()));

        assertThat(page.items()).hasSize(100);
        assertThat(page.items().getFirst()).isEqualTo(read(ticket));
        assertThat(page.items().getFirst().show().movie().title()).isEqualTo("Inception");
        assertThat(page.items().get(1).bookingId()).hasToString("00000000-0000-7000-8000-000000000100");
        assertThat(rest.items())
                .extracting(booking -> booking.bookingId().toString())
                .containsExactly("00000000-0000-7000-8000-000000000001");
        assertThat(rest.nextCursor()).isNull();
        assertThat(queryService.list(new UUID(0, 5), null).items()).isEmpty();
        assertThat(fewestQueries(() -> queryService.list(customer, null))).isEqualTo(3);
    }

    /** The lowest of several counts: Hibernate also counts the jobs that start together with the application. */
    private long fewestQueries(Runnable reading) {
        Statistics statistics =
                entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        try {
            return LongStream.range(0, 5)
                    .map(count -> {
                        statistics.clear();
                        reading.run();
                        return statistics.getPrepareStatementCount();
                    })
                    .min()
                    .orElseThrow();
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    private long queriesToRead(Ticket ticket, int seats) {
        UUID customer = customerOf(ticket);
        return fewestQueries(
                () -> assertThat(queryService.find(ticket.bookingId(), customer).seats())
                        .hasSize(seats));
    }

    private BookingResponse read(Ticket ticket) {
        return queryService.find(ticket.bookingId(), customerOf(ticket));
    }

    private UUID customerOf(Ticket ticket) {
        return jdbc.queryForObject("SELECT user_id FROM bookings WHERE id = ?", UUID.class, ticket.bookingId());
    }
}
