package com.ticketledger.integration.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.service.booking.BookingCompletionService;
import com.ticketledger.service.scheduler.BookingCompletionScheduler;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.DatabaseOwner;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.RefundSteps;

/** After the show a ticket becomes a completed booking, whether somebody came or not. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
@ExtendWith(OutputCaptureExtension.class)
class BookingCompletionIntegrationTest {

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private RefundSteps steps;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DatabaseOwner owner;

    @Autowired
    private BookingCompletionScheduler scheduler;

    @Autowired
    private BookingCompletionService service;

    @BeforeEach
    void createAdmin() {
        bookings.createAdmin();
    }

    @Test
    void ticketIsCompletedOnceWhenTheShowIsOver() {
        Ticket ticket = bookings.ticket();
        bookings.showBeganMinutesAgo(30);
        scheduler.completeTickets();
        assertThat(bookings.bookingStatus(ticket)).as("the show still runs").isEqualTo("CONFIRMED");

        showIsOver();
        scheduler.completeTickets();
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("COMPLETED");
        String completedAt = completedAt(ticket);
        assertThat(completedAt).isNotNull();

        scheduler.completeTickets();
        assertThat(completedAt(ticket)).as("after another run").isEqualTo(completedAt);
        assertThat(bookings.seatStatus(ticket)).isEqualTo("SOLD");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("SUCCESS");
    }

    @ParameterizedTest
    @EnumSource(
            value = BookingStatus.class,
            mode = EnumSource.Mode.EXCLUDE,
            names = {"CONFIRMED"})
    void everythingElseStaysAsItIs(BookingStatus status) {
        Ticket ticket = bookings.ticket();
        jdbc.update("UPDATE bookings SET status = ?::booking_status WHERE id = ?", status.name(), ticket.bookingId());
        showIsOver();

        scheduler.completeTickets();

        assertThat(bookings.bookingStatus(ticket)).isEqualTo(status.name());
        assertThat(completedAt(ticket)).isNull();
    }

    /** Another job pays these back. */
    @Test
    void ticketOfACancelledShowIsNotCompleted() {
        Ticket ticket = bookings.ticket();
        showIsOver();
        jdbc.update(
                "UPDATE showtimes SET status = 'CANCELLED', cancelled_at = now(), cancel_reason = 'TECHNICAL_PROBLEM'");

        scheduler.completeTickets();

        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
    }

    @Test
    void refundThatIsRefusedAfterTheEndGivesACompletedBooking() {
        steps.stripeAnswersARefundWith(ProviderRefundState.PENDING);
        Ticket ticket = bookings.ticket();
        bookings.showBeganMinutesAgo(30);
        steps.refundAllTheSame(ticket, UUID.randomUUID().toString());
        showIsOver();
        scheduler.completeTickets();
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_INITIATED");

        steps.report(ticket, "re_1", steps.refundId(ticket), "failed");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        scheduler.completeTickets();

        assertThat(bookings.bookingStatus(ticket)).isEqualTo("COMPLETED");
    }

    @Test
    void refundOfACompletedBookingThatIsRefusedLeavesItCompleted() {
        steps.stripeRefuses();
        Ticket ticket = bookings.ticket();
        showIsOver();
        scheduler.completeTickets();
        String completedAt = completedAt(ticket);

        steps.refundAllTheSame(ticket, UUID.randomUUID().toString());

        assertThat(steps.status(ticket)).isEqualTo("REFUSED");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("COMPLETED");
        assertThat(completedAt(ticket)).isEqualTo(completedAt);
    }

    @Test
    void oneThatFailsDoesNotStopTheOthers() {
        List<Ticket> tickets = List.of(bookings.ticket(), bookings.ticket(), bookings.ticket());
        Ticket broken = tickets.get(1);
        showIsOver();
        owner.execute("ALTER TABLE bookings ADD CONSTRAINT saving_fails CHECK (status <> 'COMPLETED' OR id <> '"
                + broken.bookingId() + "') NOT VALID");
        try {
            scheduler.completeTickets();
        } finally {
            owner.execute("ALTER TABLE bookings DROP CONSTRAINT saving_fails");
        }
        assertThat(tickets).extracting(bookings::bookingStatus).containsExactly("COMPLETED", "CONFIRMED", "COMPLETED");

        scheduler.completeTickets();
        assertThat(bookings.bookingStatus(broken)).isEqualTo("COMPLETED");
    }

    /** Without the lock of the job, which only one server at a time gets. */
    @Test
    void jobTwiceAndARefundAtOnceLoseNothing(CapturedOutput output) throws Exception {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        showIsOver();
        for (int round = 0; round < 8; round++) {
            Ticket refunded = bookings.ticket();
            Ticket other = bookings.ticket();

            List<Integer> answers = AtOnce.run(List.of(
                    () -> steps.refundAllTheSame(refunded, UUID.randomUUID().toString())
                            .getStatus()
                            .value(),
                    this::runWithoutLock,
                    this::runWithoutLock));

            assertThat(answers.getFirst()).isEqualTo(200);
            assertThat(bookings.bookingStatus(refunded)).isEqualTo("REFUNDED");
            assertThat(bookings.bookingStatus(other)).isEqualTo("COMPLETED");
        }
        // Without the lock on the booking only its version saves the data, and a run fails each time.
        assertThat(output).doesNotContain("was not completed and is tried again");
    }

    private int runWithoutLock() {
        service.completeTickets();
        return 0;
    }

    private String completedAt(Ticket ticket) {
        return bookings.text("SELECT completed_at::text FROM bookings WHERE id = ?", ticket.bookingId());
    }

    private void showIsOver() {
        jdbc.update("""
                UPDATE showtimes SET start_time = now() - interval '3 hours', end_time = now() - interval '1 second',
                                     free_at = now()
                WHERE id = ?
                """, PaidBookings.SHOWTIME);
    }
}
