package com.ticketledger.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.jdbc.Sql;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.BookingSeat;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Seat;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.enums.SeatStatus;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.SeatRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.Money;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.ProviderPayment;
import com.ticketledger.service.scheduler.BookingCleanupScheduler;
import com.ticketledger.support.IntegrationTest;

@IntegrationTest
class BookingCleanupIntegrationTest {

    private static final UUID SEEDED_USER_ID = UUID.fromString("01937b5c-a666-7000-8000-666666666666");
    private static final UUID SHOWTIME_ID = UUID.fromString("77777777-7777-7777-7777-777777777777");
    private static final UUID SEAT_ID = UUID.fromString("88888888-8888-8888-8888-888888888881");

    @Autowired
    private BookingCleanupScheduler bookingCleanupScheduler;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private BookingSeatRepository bookingSeatRepository;

    @Autowired
    private SeatRepository seatRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ShowtimeRepository showtimeRepository;

    @Autowired
    private PaymentGateway paymentGateway;

    @Test
    @Sql("/sql/seed_test_data.sql")
    void cleanup_shouldSkipHeldBookingsInsideThirtySecondSafetyBuffer() {
        Booking booking = createHeldBookingForCleanup(Instant.now().minusSeconds(10), true);

        bookingCleanupScheduler.cleanupAndVerifyExpiredBookings();

        Booking refreshed = bookingRepository.findById(booking.getId()).orElseThrow();
        assertThat(refreshed.getStatus()).isEqualTo(BookingStatus.HELD);
        verify(paymentGateway, never()).verifyPaymentStatus(anyString());
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void cleanup_shouldExpireAbandonedBookingWithoutGatewayVerification() {
        Booking booking = createHeldBookingForCleanup(Instant.now().minusSeconds(120), false);

        bookingCleanupScheduler.cleanupAndVerifyExpiredBookings();

        Booking refreshedBooking = bookingRepository.findById(booking.getId()).orElseThrow();
        Seat refreshedSeat = seatRepository.findById(SEAT_ID).orElseThrow();
        Payment refreshedPayment =
                paymentRepository.findByBookingId(booking.getId()).orElseThrow();

        assertThat(refreshedBooking.getStatus()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(refreshedSeat.getStatus()).isEqualTo(SeatStatus.AVAILABLE);
        assertThat(refreshedPayment.getStatus()).isEqualTo(PaymentStatus.FAILED);
        verify(paymentGateway, never()).verifyPaymentStatus(anyString());
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void cleanup_shouldReclaimWhenGatewayVerifiesSuccess() {
        Booking booking = createHeldBookingForCleanup(Instant.now().minusSeconds(120), true);
        when(paymentGateway.verifyPaymentStatus("pi_cleanup_pending")).thenReturn(paid("10.00"));

        bookingCleanupScheduler.cleanupAndVerifyExpiredBookings();

        Booking refreshedBooking = bookingRepository.findById(booking.getId()).orElseThrow();
        Seat refreshedSeat = seatRepository.findById(SEAT_ID).orElseThrow();

        assertThat(refreshedBooking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(refreshedSeat.getStatus()).isEqualTo(SeatStatus.SOLD);
        assertThat(paymentRepository
                        .findByBookingId(booking.getId())
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(PaymentStatus.SUCCESS);
        verify(paymentGateway).verifyPaymentStatus("pi_cleanup_pending");
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void cleanup_shouldExpireWhenGatewayVerifiesFailure() {
        Booking booking = createHeldBookingForCleanup(Instant.now().minusSeconds(120), true);
        when(paymentGateway.verifyPaymentStatus("pi_cleanup_pending"))
                .thenReturn(new ProviderPayment(PaymentStatus.FAILED, null));

        bookingCleanupScheduler.cleanupAndVerifyExpiredBookings();

        Booking refreshedBooking = bookingRepository.findById(booking.getId()).orElseThrow();
        Seat refreshedSeat = seatRepository.findById(SEAT_ID).orElseThrow();
        Payment refreshedPayment =
                paymentRepository.findByBookingId(booking.getId()).orElseThrow();

        assertThat(refreshedBooking.getStatus()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(refreshedSeat.getStatus()).isEqualTo(SeatStatus.AVAILABLE);
        assertThat(refreshedPayment.getStatus()).isEqualTo(PaymentStatus.FAILED);
        verify(paymentGateway).verifyPaymentStatus("pi_cleanup_pending");
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void cleanup_shouldWaitWhenGatewayStillPending() {
        Booking booking = createHeldBookingForCleanup(Instant.now().minusSeconds(120), true);
        when(paymentGateway.verifyPaymentStatus("pi_cleanup_pending"))
                .thenReturn(new ProviderPayment(PaymentStatus.PENDING, null));

        bookingCleanupScheduler.cleanupAndVerifyExpiredBookings();

        Booking refreshedBooking = bookingRepository.findById(booking.getId()).orElseThrow();
        Seat refreshedSeat = seatRepository.findById(SEAT_ID).orElseThrow();
        Payment refreshedPayment =
                paymentRepository.findByBookingId(booking.getId()).orElseThrow();

        assertThat(refreshedBooking.getStatus()).isEqualTo(BookingStatus.HELD);
        assertThat(refreshedSeat.getStatus()).isEqualTo(SeatStatus.HELD);
        assertThat(refreshedPayment.getStatus()).isEqualTo(PaymentStatus.PENDING);
        verify(paymentGateway).verifyPaymentStatus("pi_cleanup_pending");
    }

    private static ProviderPayment paid(String amount) {
        return new ProviderPayment(PaymentStatus.SUCCESS, new Money(new BigDecimal(amount), "INR"));
    }

    private Booking createHeldBookingForCleanup(Instant lockedUntil, boolean withProviderTransactionId) {
        User user = userRepository.findById(SEEDED_USER_ID).orElseThrow();
        Showtime showtime = showtimeRepository.findById(SHOWTIME_ID).orElseThrow();
        Seat seat = seatRepository.findById(SEAT_ID).orElseThrow();

        Booking booking = new Booking();
        booking.setUser(user);
        booking.setShowtime(showtime);
        booking.setStatus(BookingStatus.HELD);
        booking.setLockedUntil(lockedUntil);
        booking = bookingRepository.save(booking);

        bookingSeatRepository.save(new BookingSeat(booking, seat, BigDecimal.valueOf(10)));

        seat.setStatus(SeatStatus.HELD);
        seatRepository.save(seat);

        Payment payment = new Payment();
        payment.setBooking(booking);
        payment.setAmount(BigDecimal.valueOf(10));
        payment.setCurrency("INR");
        payment.setProvider(PaymentProvider.STRIPE);
        payment.setStatus(PaymentStatus.PENDING);
        if (withProviderTransactionId) {
            payment.setProviderTransactionId("pi_cleanup_pending");
        }
        paymentRepository.save(payment);

        return booking;
    }
}
