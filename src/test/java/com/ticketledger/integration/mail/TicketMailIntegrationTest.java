package com.ticketledger.integration.mail;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.RefundSteps;

/** The mail about a ticket. It is written while the payment is saved, so nothing in it may stop that. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
@ExtendWith(OutputCaptureExtension.class)
class TicketMailIntegrationTest {

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private RefundSteps steps;

    @Autowired
    private JdbcTemplate jdbc;

    private Ticket hold;

    @BeforeEach
    void holdForAShowOnSaturday() {
        hold = bookings.opened(-5);
        jdbc.update("UPDATE seats SET seat_row = 'F', seat_number = 12 WHERE id = ?", hold.seatId());
        jdbc.update(
                "UPDATE showtimes SET start_time = '2030-01-05T19:30:00Z', end_time = '2030-01-05T22:00:00Z',"
                        + " free_at = '2030-01-05T22:00:00Z' WHERE id = ?",
                PaidBookings.SHOWTIME);
    }

    /** In UTC the show begins on Saturday, in the cinema it is Sunday already. */
    @Test
    void saysWhatWhereAndWhenInTheTimeOfTheCinema() {
        jdbc.update("UPDATE theaters SET address = 'Linking Road 1'");
        jdbc.update("""
                INSERT INTO seats (id, showtime_id, seat_type_id, seat_row, seat_number, x, y, status, version)
                SELECT uuidv7(), showtime_id, seat_type_id, 'F', 2, 500, 500, 'HELD', 0 FROM seats WHERE id = ?
                """, hold.seatId());
        jdbc.update(
                "INSERT INTO booking_seats SELECT ?, id, 250, now() FROM seats WHERE seat_row = 'F' AND seat_number = 2",
                hold.bookingId());

        steps.pay(hold);

        assertThat(mail()).isEqualTo("""
                Your payment of 250.00 INR has arrived, and the seats are yours.

                Movie: Inception
                Cinema: PVR Icon, Linking Road 1, Mumbai
                Screen: IMAX Hall 1
                Start: Sunday, 6 January 2030, 01:00 (Asia/Kolkata)
                Seats: F2, F12
                Total: 250.00 INR

                Booking: %s
                """.formatted(hold.bookingId()));
    }

    @Test
    void hiddenShowAndNamesWithLineBreaksDoNotStopThePayment() {
        for (String table : List.of("seat_types", "screens", "movies", "theaters")) {
            jdbc.update("UPDATE " + table + " SET deleted_at = now()");
        }
        jdbc.update("UPDATE movies SET title = ?", "100 %s\r\nTotal: 0.00 INR\u2028\u0007$1");

        steps.pay(hold);

        assertThat(bookings.bookingStatus(hold)).isEqualTo("CONFIRMED");
        assertThat(mail()).contains("Movie: 100 %s Total: 0.00 INR $1\n").contains("Cinema: PVR Icon, Mumbai\n");
    }

    /** Any admin can write a title, and every customer who buys reads it in a real mail of ours. */
    @Test
    void namesCannotPutALinkIntoTheMail() {
        jdbc.update("UPDATE movies SET title = 'Refund at https://evil.example/pay'");
        jdbc.update("UPDATE screens SET name = 'www.evil.example'");
        jdbc.update("UPDATE theaters SET name = 'a.evil.example', city = 'b@evil.example', address = '1.2.3.4/pay'");

        steps.pay(hold);

        assertThat(mail())
                .contains("Movie: Refund at https: evil. example/pay\n")
                .contains("Cinema: a. evil. example, 1. 2. 3. 4/pay, b@evil. example\n")
                .contains("Screen: www. evil. example\n");
    }

    /** PostgreSQL and Java each have their own list of time zones. */
    @Test
    void unknownTimeZoneDoesNotStopThePayment(CapturedOutput output) {
        jdbc.update("UPDATE theaters SET time_zone = 'Mars/Phobos'");

        steps.pay(hold);

        assertThat(bookings.bookingStatus(hold)).isEqualTo("CONFIRMED");
        assertThat(mail()).contains("Start: Saturday, 5 January 2030, 19:30 UTC\n");
        assertThat(output).contains("Mars/Phobos");
    }

    private String mail() {
        return jdbc.queryForObject("SELECT body FROM mails WHERE kind = 'BOOKING_CONFIRMED'", String.class);
    }
}
