package com.ticketledger.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.domain.enums.ShowtimeStatus;
import com.ticketledger.dto.AdminRefundRequest;
import com.ticketledger.dto.ApiResponse;
import com.ticketledger.dto.AuthResponse;
import com.ticketledger.dto.LoginRequest;
import com.ticketledger.dto.UpdateShowtimeStatusRequest;
import com.ticketledger.support.IntegrationTest;

@IntegrationTest
class AdminSecurityIntegrationTest {

    @Autowired
    private RestTestClient restClient;

    // From seed_admin_security.sql: admin A manages theatre A, admin B manages theatre B.
    private static final UUID SHOWTIME_A_ID = UUID.fromString("01937b5c-6666-7000-8000-00000000000a");
    private static final UUID SHOWTIME_B_ID = UUID.fromString("01937b5c-6666-7000-8000-00000000000b");

    private static final UUID BOOKING_B_ID = UUID.fromString("01937b5c-8888-7000-8000-999999999999");

    @Test
    @Sql("/sql/seed_admin_security.sql")
    void verifyStrictTheaterIsolation() {
        String adminAToken = login("adminA@example.com", "password");
        UpdateShowtimeStatusRequest pauseRequest =
                new UpdateShowtimeStatusRequest(ShowtimeStatus.PAUSED, "Malicious Pause");

        restClient
                .patch()
                .uri("/api/v1/admin/showtimes/{id}/status", SHOWTIME_B_ID)
                .header("Authorization", "Bearer " + adminAToken)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .body(pauseRequest)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.error.code")
                .isEqualTo("THEATER_ACCESS_DENIED");
        AdminRefundRequest refundRequest = new AdminRefundRequest("Malicious Refund");

        restClient
                .post()
                .uri("/api/v1/admin/bookings/{id}/refund", BOOKING_B_ID)
                .header("Authorization", "Bearer " + adminAToken)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .body(refundRequest)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.error.code")
                .isEqualTo("THEATER_ACCESS_DENIED");
        UpdateShowtimeStatusRequest validPauseRequest =
                new UpdateShowtimeStatusRequest(ShowtimeStatus.PAUSED, "Emergency Pause");

        restClient
                .patch()
                .uri("/api/v1/admin/showtimes/{id}/status", SHOWTIME_A_ID)
                .header("Authorization", "Bearer " + adminAToken)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .body(validPauseRequest)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.success")
                .isEqualTo(true)
                .jsonPath("$.data.status")
                .isEqualTo("PAUSED");
    }

    private String login(String email, String password) {
        LoginRequest loginRequest = new LoginRequest(email, password);
        ApiResponse<AuthResponse> response = restClient
                .post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(loginRequest)
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(new ParameterizedTypeReference<ApiResponse<AuthResponse>>() {})
                .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.data()).isNotNull();
        return response.data().accessToken();
    }
}
