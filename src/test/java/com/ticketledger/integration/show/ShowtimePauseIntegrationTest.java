package com.ticketledger.integration.show;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.domain.entity.AdminAuditLog;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Seat;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.enums.AdminLogStatus;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.SeatStatus;
import com.ticketledger.domain.enums.ShowtimeStatus;
import com.ticketledger.domain.repository.AdminAuditLogRepository;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.SeatRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.dto.show.ShowtimeStatusResponse;
import com.ticketledger.dto.show.UpdateShowtimeStatusRequest;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** An admin may pause a showtime whose seats are only held, but not one with sold tickets. */
@IntegrationTest
class ShowtimePauseIntegrationTest {

    @Autowired
    private RestTestClient restClient;

    @Autowired
    private Logins logins;

    @Autowired
    private ShowtimeRepository showtimeRepository;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private SeatRepository seatRepository;

    @Autowired
    private AdminAuditLogRepository adminAuditLogRepository;

    // IDs from seed_showtime_pause_test.sql
    private static final UUID ADMIN_ID = UUID.fromString("01937b5c-9666-7000-8000-000000000001");
    private static final UUID SHOWTIME_WITH_HELD_ID = UUID.fromString("01937b5c-9444-7000-8000-000000000001");
    private static final UUID SHOWTIME_WITH_CONFIRMED_ID = UUID.fromString("01937b5c-9444-7000-8000-000000000002");

    private static final UUID HELD_BOOKING_1_ID = UUID.fromString("01937b5c-9888-7000-8000-000000000001");
    private static final UUID HELD_BOOKING_2_ID = UUID.fromString("01937b5c-9888-7000-8000-000000000002");
    private static final UUID CONFIRMED_BOOKING_ID = UUID.fromString("01937b5c-9888-7000-8000-000000000003");

    private static final UUID HELD_SEAT_1_ID = UUID.fromString("01937b5c-9555-7000-8000-000000000001");
    private static final UUID HELD_SEAT_2_ID = UUID.fromString("01937b5c-9555-7000-8000-000000000002");
    private static final UUID SOLD_SEAT_1_ID = UUID.fromString("01937b5c-9555-7000-8000-000000000003");
    private static final UUID SOLD_SEAT_2_ID = UUID.fromString("01937b5c-9555-7000-8000-000000000004");

    private String adminToken;

    @BeforeEach
    void setup() {
        adminToken = logins.tokenOf("admin@test.com");
    }

    @Test
    @Sql("/sql/seed_showtime_pause_test.sql")
    void pauseShowtime_withHeldBookings_shouldSucceed() {
        String idempotencyKey = UUID.randomUUID().toString();
        UpdateShowtimeStatusRequest request =
                new UpdateShowtimeStatusRequest(ShowtimeStatus.PAUSED, "Test pause with HELD bookings");
        ShowtimeStatusResponse response = restClient
                .patch()
                .uri("/api/v1/admin/showtimes/{id}/status", SHOWTIME_WITH_HELD_ID)
                .header("Authorization", "Bearer " + adminToken)
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<ShowtimeStatusResponse>() {})
                .returnResult()
                .getResponseBody();
        assertThat(response).isNotNull();
        assertThat(response.showtimeId()).isEqualTo(SHOWTIME_WITH_HELD_ID);
        assertThat(response.status()).isEqualTo("PAUSED");
        assertThat(response.affectedBookings()).isEqualTo(2);
        assertThat(response.seatsReleased()).isEqualTo(2);
        Showtime updatedShowtime =
                showtimeRepository.findById(SHOWTIME_WITH_HELD_ID).orElseThrow();
        assertThat(updatedShowtime.getStatus()).isEqualTo(ShowtimeStatus.PAUSED);
        Booking booking1 = bookingRepository.findById(HELD_BOOKING_1_ID).orElseThrow();
        Booking booking2 = bookingRepository.findById(HELD_BOOKING_2_ID).orElseThrow();
        assertThat(booking1.getStatus()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(booking2.getStatus()).isEqualTo(BookingStatus.EXPIRED);
        Seat seat1 = seatRepository.findById(HELD_SEAT_1_ID).orElseThrow();
        Seat seat2 = seatRepository.findById(HELD_SEAT_2_ID).orElseThrow();
        assertThat(seat1.getStatus()).isEqualTo(SeatStatus.AVAILABLE);
        assertThat(seat2.getStatus()).isEqualTo(SeatStatus.AVAILABLE);
        AdminAuditLog auditLog = findAuditLog(idempotencyKey).orElseThrow();
        assertThat(auditLog.getAdminUser().getId()).isEqualTo(ADMIN_ID);
        assertThat(auditLog.getAction()).isEqualTo(AdminLogAction.PAUSE_SHOWTIME);
        assertThat(auditLog.getReason()).contains("Test pause with HELD bookings");
        assertThat(auditLog.getStatus()).isEqualTo(AdminLogStatus.COMPLETED);
        assertThat(auditLog.getShowtime().getId()).isEqualTo(SHOWTIME_WITH_HELD_ID);
    }

    @Test
    @Sql("/sql/seed_showtime_pause_test.sql")
    void pauseShowtime_withConfirmedBookings_shouldFail() {
        String idempotencyKey = UUID.randomUUID().toString();
        UpdateShowtimeStatusRequest request =
                new UpdateShowtimeStatusRequest(ShowtimeStatus.PAUSED, "Test pause with CONFIRMED bookings");
        restClient
                .patch()
                .uri("/api/v1/admin/showtimes/{id}/status", SHOWTIME_WITH_CONFIRMED_ID)
                .header("Authorization", "Bearer " + adminToken)
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("SHOWTIME_HAS_SOLD_TICKETS")
                .jsonPath("$.detail")
                .value(msg -> assertThat(msg.toString()).contains("Cannot pause showtime with active sold tickets"));
        Showtime showtime =
                showtimeRepository.findById(SHOWTIME_WITH_CONFIRMED_ID).orElseThrow();
        assertThat(showtime.getStatus()).isEqualTo(ShowtimeStatus.ACTIVE);
        Booking booking = bookingRepository.findById(CONFIRMED_BOOKING_ID).orElseThrow();
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        Seat seat1 = seatRepository.findById(SOLD_SEAT_1_ID).orElseThrow();
        Seat seat2 = seatRepository.findById(SOLD_SEAT_2_ID).orElseThrow();
        assertThat(seat1.getStatus()).isEqualTo(SeatStatus.SOLD);
        assertThat(seat2.getStatus()).isEqualTo(SeatStatus.SOLD);
        var auditLog = findAuditLog(idempotencyKey);
        assertThat(auditLog).isEmpty();
    }

    private Optional<AdminAuditLog> findAuditLog(String idempotencyKey) {
        return adminAuditLogRepository.findAll().stream()
                .filter(log -> idempotencyKey.equals(log.getIdempotencyKey()))
                .findFirst();
    }
}
