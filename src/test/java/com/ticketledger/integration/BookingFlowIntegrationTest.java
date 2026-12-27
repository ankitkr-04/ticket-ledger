package com.ticketledger.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.config.StripeProperties;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.dto.ApiResponse;
import com.ticketledger.dto.AuthResponse;
import com.ticketledger.dto.BookingResponse;
import com.ticketledger.dto.CreateBookingRequest;
import com.ticketledger.dto.LoginRequest;
import com.ticketledger.dto.RefreshTokenRequest;
import com.ticketledger.dto.RegisterRequest;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.StripeWebhooks;

import io.micrometer.core.instrument.MeterRegistry;

@IntegrationTest
class BookingFlowIntegrationTest {
    private static final String PASSWORD = "SecurePass123";
    private static final String GLOBAL_THEATER_TAG = "global";

    @Autowired
    private RestTestClient restClient;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private StripeProperties stripeProperties;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    // IDs from seed_test_data.sql
    private static final String THEATER_ID = "01937b5c-a000-7000-8000-000000000001";
    private static final UUID SHOWTIME_ID = UUID.fromString("01937b5c-a444-7000-8000-444444444444");
    private static final UUID SEAT_1_ID = UUID.fromString("01937b5c-a555-7000-8000-555555555551");
    private static final UUID SEAT_2_ID = UUID.fromString("01937b5c-a555-7000-8000-555555555552");

    @Test
    @Sql("/sql/seed_test_data.sql")
    void shouldCompleteFullBookingFlow_RegisterLoginAndBook() throws Exception {
        String newUserEmail = "integrationtest@example.com";
        String password = "SecurePass123";

        RegisterRequest registerRequest = new RegisterRequest(newUserEmail, password, null, null, null);

        ApiResponse<AuthResponse> registerResponse = restClient
                .post()
                .uri("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(registerRequest)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(new ParameterizedTypeReference<ApiResponse<AuthResponse>>() {})
                .returnResult()
                .getResponseBody();
        assertThat(registerResponse).isNotNull();
        assertThat(registerResponse.success()).isTrue();
        assertThat(registerResponse.data()).isNotNull();
        assertThat(registerResponse.data().accessToken()).isNotBlank();
        assertThat(registerResponse.data().refreshToken()).isNotBlank();
        assertThat(registerResponse.data().expiresInMs()).isPositive();
        LoginRequest loginRequest = new LoginRequest(newUserEmail, password);

        ApiResponse<AuthResponse> loginResponse = restClient
                .post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(loginRequest)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<ApiResponse<AuthResponse>>() {})
                .returnResult()
                .getResponseBody();
        assertThat(loginResponse).isNotNull();
        assertThat(loginResponse.success()).isTrue();
        assertThat(loginResponse.data()).isNotNull();

        String accessToken = loginResponse.data().accessToken();
        String refreshToken = loginResponse.data().refreshToken();

        assertThat(accessToken).isNotBlank();
        assertThat(refreshToken).isNotBlank();
        CreateBookingRequest bookingRequest = new CreateBookingRequest(SHOWTIME_ID, List.of(SEAT_1_ID, SEAT_2_ID));

        UUID idempotencyKey = UUID.randomUUID();

        ApiResponse<BookingResponse> bookingResponse = restClient
                .post()
                .uri("/api/v1/bookings")
                .header("Authorization", "Bearer " + accessToken)
                .header("Idempotency-Key", idempotencyKey.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .body(bookingRequest)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(new ParameterizedTypeReference<ApiResponse<BookingResponse>>() {})
                .returnResult()
                .getResponseBody();
        assertThat(bookingResponse).isNotNull();
        assertThat(bookingResponse.success()).isTrue();
        assertThat(bookingResponse.data()).isNotNull();

        BookingResponse booking = bookingResponse.data();
        assertThat(booking.bookingId()).isNotNull();
        assertThat(booking.status().name()).isEqualTo("HELD");
        assertThat(booking.seats()).hasSize(2);
        assertThat(booking.payment()).isNotNull();
        assertThat(booking.payment().status().name()).isEqualTo("PENDING");
        assertThat(booking.payment().provider().name()).isEqualTo("STRIPE");
        assertThat(booking.amount()).isNotNull();
        assertThat(booking.amount().total()).isPositive();
        assertThat(booking.amount().currency()).isEqualTo("INR");
        String webhookPayload = StripeWebhooks.payload(
                StripeWebhooks.SUCCEEDED,
                booking.payment().paymentId(),
                "pi_test_" + booking.payment().paymentId());

        restClient
                .post()
                .uri("/api/v1/webhooks/payment")
                .header("Stripe-Signature", StripeWebhooks.signature(webhookPayload, stripeProperties.webhookSecret()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(webhookPayload)
                .exchange()
                .expectStatus()
                .isOk();

        assertThat(bookingRepository.findById(booking.bookingId()))
                .isPresent()
                .get()
                .extracting((Function<? super Booking, BookingStatus>) Booking::getStatus)
                .isEqualTo(BookingStatus.CONFIRMED);

        assertThat(paymentRepository.findById(booking.payment().paymentId()))
                .isPresent()
                .get()
                .satisfies(savedPayment -> {
                    assertThat(savedPayment.getStatus()).isEqualTo(PaymentStatus.SUCCESS);
                    assertThat(savedPayment.getProviderCapturedAt()).isNotNull();
                });
        ApiResponse<BookingResponse> idempotentResponse = restClient
                .post()
                .uri("/api/v1/bookings")
                .header("Authorization", "Bearer " + accessToken)
                .header("Idempotency-Key", idempotencyKey.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .body(bookingRequest)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(new ParameterizedTypeReference<ApiResponse<BookingResponse>>() {})
                .returnResult()
                .getResponseBody();

        assertThat(idempotentResponse).isNotNull();
        assertThat(idempotentResponse.data().bookingId()).isEqualTo(booking.bookingId());
        UUID newIdempotencyKey = UUID.randomUUID();

        restClient
                .post()
                .uri("/api/v1/bookings")
                .header("Authorization", "Bearer " + accessToken)
                .header("Idempotency-Key", newIdempotencyKey.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .body(bookingRequest)
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.success")
                .isEqualTo(false)
                .jsonPath("$.error.code")
                .isEqualTo("SEAT_ALREADY_BOOKED");

        assertMetricCount("business.booking.attempt", "success", "none", THEATER_ID, 2);
        assertMetricLatency("business.booking.attempt.latency", "success", THEATER_ID);
        assertMetricCount("business.booking.attempt", "failure", "SEAT_ALREADY_BOOKED", THEATER_ID, 1);
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void shouldPreventUnauthorizedBooking_WithoutToken() {
        CreateBookingRequest bookingRequest = new CreateBookingRequest(SHOWTIME_ID, List.of(SEAT_1_ID));
        restClient
                .post()
                .uri("/api/v1/bookings")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .body(bookingRequest)
                .exchange()
                .expectStatus()
                .isUnauthorized();
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void shouldRejectBooking_WithInvalidToken() {
        CreateBookingRequest bookingRequest = new CreateBookingRequest(SHOWTIME_ID, List.of(SEAT_1_ID));
        restClient
                .post()
                .uri("/api/v1/bookings")
                .header("Authorization", "Bearer invalid.jwt.token")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .body(bookingRequest)
                .exchange()
                .expectStatus()
                .isUnauthorized();
    }

    @Test
    void shouldRejectRegistration_WhenEmailAlreadyExists() {
        String email = "duplicate@example.com";
        RegisterRequest firstRequest = new RegisterRequest(email, "password123", null, null, null);

        restClient
                .post()
                .uri("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(firstRequest)
                .exchange()
                .expectStatus()
                .isCreated();
        RegisterRequest duplicateRequest = new RegisterRequest(email, "differentPassword", null, null, null);

        restClient
                .post()
                .uri("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(duplicateRequest)
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.success")
                .isEqualTo(false)
                .jsonPath("$.error.code")
                .isEqualTo("EMAIL_ALREADY_EXISTS")
                .jsonPath("$.error.message")
                .value(message -> assertThat(message.toString()).containsIgnoringCase("email already in use"));
    }

    @Test
    void shouldRejectLogin_WithInvalidCredentials() {
        String email = "validuser@example.com";
        String correctPassword = "CorrectPassword123";
        RegisterRequest registerRequest = new RegisterRequest(email, correctPassword, null, null, null);

        restClient
                .post()
                .uri("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(registerRequest)
                .exchange()
                .expectStatus()
                .isCreated();
        LoginRequest wrongPasswordRequest = new LoginRequest(email, "WrongPassword");

        restClient
                .post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(wrongPasswordRequest)
                .exchange()
                .expectStatus()
                .isUnauthorized();
    }

    @Test
    void shouldRefreshTokenSuccessfully() throws Exception {
        String email = "refreshtest@example.com";
        RegisterRequest registerRequest = new RegisterRequest(email, "password123", null, null, null);

        ApiResponse<AuthResponse> registerResponse = restClient
                .post()
                .uri("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(registerRequest)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(new ParameterizedTypeReference<ApiResponse<AuthResponse>>() {})
                .returnResult()
                .getResponseBody();

        String originalRefreshToken = registerResponse.data().refreshToken();
        String originalAccessToken = registerResponse.data().accessToken();
        Thread.sleep(1000);
        RefreshTokenRequest refreshRequest = new RefreshTokenRequest(originalRefreshToken);

        ApiResponse<AuthResponse> refreshResponse = restClient
                .post()
                .uri("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .body(refreshRequest)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<ApiResponse<AuthResponse>>() {})
                .returnResult()
                .getResponseBody();
        assertThat(refreshResponse).isNotNull();
        assertThat(refreshResponse.success()).isTrue();
        assertThat(refreshResponse.data().refreshToken()).isNotEqualTo(originalRefreshToken);
        assertThat(refreshResponse.data().accessToken()).isNotEqualTo(originalAccessToken);

        // Somebody uses the old token again, so one of the two holders is a thief: both lose their session.
        refreshExpectingUnauthorized(originalRefreshToken);
        refreshExpectingUnauthorized(refreshResponse.data().refreshToken());
    }

    @Test
    void shouldStoreOnlyTheHashOfARefreshToken() {
        AuthResponse tokens = register("hashedtoken@example.com");

        List<String> stored = jdbcTemplate.queryForList("SELECT t::text FROM refresh_tokens t", String.class);

        assertThat(stored).hasSize(1).noneMatch(row -> row.contains(tokens.refreshToken()));
    }

    @Test
    void shouldAnswerForbiddenWithBody_WhenCustomerOpensMetrics() {
        AuthResponse tokens = register("curious@example.com");

        restClient
                .get()
                .uri("/actuator/metrics")
                .header("Authorization", "Bearer " + tokens.accessToken())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.error.code")
                .isEqualTo("ACCESS_DENIED");
    }

    @Test
    void shouldReplaceAnOldBcryptHashAtLogin() {
        String email = "oldhash@example.com";
        register(email);
        jdbcTemplate.update(
                "UPDATE users SET password_hash = ? WHERE email = ?",
                new BCryptPasswordEncoder().encode(PASSWORD),
                email);

        restClient
                .post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest(email, PASSWORD))
                .exchange()
                .expectStatus()
                .isOk();

        String hash =
                jdbcTemplate.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, email);
        assertThat(hash).startsWith("{argon2}$argon2id$");
    }

    private AuthResponse register(String email) {
        return restClient
                .post()
                .uri("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest(email, PASSWORD, null, null, null))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(new ParameterizedTypeReference<ApiResponse<AuthResponse>>() {})
                .returnResult()
                .getResponseBody()
                .data();
    }

    private void refreshExpectingUnauthorized(String refreshToken) {
        restClient
                .post()
                .uri("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RefreshTokenRequest(refreshToken))
                .exchange()
                .expectStatus()
                .isUnauthorized();
    }

    private void assertMetricCount(String name, String status, String reason, String theaterId, double expectedCount) {
        String expectedTheaterTag = theaterId == null ? GLOBAL_THEATER_TAG : theaterId;
        double count = meterRegistry
                .counter(name, "status", status, "reason", reason, "theater_id", expectedTheaterTag)
                .count();
        assertThat(count).isEqualTo(expectedCount);
    }

    private void assertMetricLatency(String name, String status, String theaterId) {
        String expectedTheaterTag = theaterId == null ? GLOBAL_THEATER_TAG : theaterId;
        var timer = meterRegistry.timer(name, "status", status, "theater_id", expectedTheaterTag);
        assertThat(timer.count()).isGreaterThan(0);
        assertThat(timer.totalTime(java.util.concurrent.TimeUnit.MILLISECONDS)).isGreaterThan(0);
    }
}
