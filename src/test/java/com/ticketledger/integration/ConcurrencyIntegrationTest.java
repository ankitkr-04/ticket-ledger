package com.ticketledger.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.repository.SeatRepository;
import com.ticketledger.dto.ApiResponse;
import com.ticketledger.dto.BookingResponse;
import com.ticketledger.dto.CreateBookingRequest;
import com.ticketledger.security.JwtService;
import com.ticketledger.support.IntegrationTest;

@IntegrationTest
public class ConcurrencyIntegrationTest {

    @Autowired
    private RestTestClient restClient;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private SeatRepository seatRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    // IDs match src/test/resources/sql/seed_test_data.sql
    private static final UUID SHOWTIME_ID = UUID.fromString("01937b5c-a444-7000-8000-444444444444");
    private static final UUID SEAT_1_ID = UUID.fromString("01937b5c-a555-7000-8000-555555555551");
    private static final UUID SEAT_2_ID = UUID.fromString("01937b5c-a555-7000-8000-555555555552");

    private String authToken;

    @BeforeEach
    void setUp() {
        authToken = jwtService.generateToken("test@example.com");
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void shouldPreventDoubleBooking_When5ConcurrentRequestsArrive() throws Exception {
        CreateBookingRequest request = new CreateBookingRequest(SHOWTIME_ID, List.of(SEAT_1_ID, SEAT_2_ID));
        CountDownLatch start = new CountDownLatch(1);

        List<Future<HttpStatusCode>> answers = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 5; i++) {
                answers.add(executor.submit(() -> {
                    start.await();
                    return restClient
                            .post()
                            .uri("/api/v1/bookings")
                            .header("Authorization", "Bearer " + authToken)
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(request)
                            .exchange()
                            .returnResult()
                            .getStatus();
                }));
            }
            start.countDown();
        }

        List<HttpStatusCode> statuses = new ArrayList<>();
        for (var answer : answers) {
            statuses.add(answer.get());
        }
        assertThat(statuses)
                .containsExactlyInAnyOrder(
                        HttpStatus.CREATED,
                        HttpStatus.CONFLICT,
                        HttpStatus.CONFLICT,
                        HttpStatus.CONFLICT,
                        HttpStatus.CONFLICT);
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void shouldReturnTheSameBooking_WhenOneRequestArrivesSeveralTimesAtOnce() throws Exception {
        UUID idempotencyKey = UUID.randomUUID();
        CreateBookingRequest request = new CreateBookingRequest(SHOWTIME_ID, List.of(SEAT_1_ID));
        CountDownLatch start = new CountDownLatch(1);

        List<Future<ApiResponse<BookingResponse>>> answers = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 5; i++) {
                answers.add(executor.submit(() -> {
                    start.await();
                    return book(request, idempotencyKey);
                }));
            }
            start.countDown();
        }

        Set<UUID> bookings = new HashSet<>();
        for (var answer : answers) {
            bookings.add(answer.get().data().bookingId());
        }
        assertThat(bookings).hasSize(1);
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void shouldTryAgain_WhenSeatsStayLockedLongerThanTheTimeout() throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> otherBooking = executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                seatRepository.lockSeats(List.of(SEAT_1_ID));
                locked.countDown();
                // Longer than the lock timeout of three seconds, so the first attempt has to fail.
                sleep(Duration.ofMillis(3500));
            }));
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();

            var response = book(new CreateBookingRequest(SHOWTIME_ID, List.of(SEAT_1_ID)), UUID.randomUUID());

            assertThat(response.data().status()).isEqualTo(BookingStatus.HELD);
            otherBooking.get();
        }
    }

    private ApiResponse<BookingResponse> book(CreateBookingRequest request, UUID idempotencyKey) {
        return restClient
                .post()
                .uri("/api/v1/bookings")
                .header("Authorization", "Bearer " + authToken)
                .header("Idempotency-Key", idempotencyKey.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(new ParameterizedTypeReference<ApiResponse<BookingResponse>>() {})
                .returnResult()
                .getResponseBody();
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void shouldGiveEveryConcurrentRequestItsOwnRequestId() throws Exception {
        int requests = 10;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> requestIds = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < requests; i++) {
                requestIds.add(executor.submit(() -> {
                    start.await();
                    return restClient
                            .post()
                            .uri("/api/v1/bookings")
                            .header("Authorization", "Bearer " + authToken)
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(new CreateBookingRequest(SHOWTIME_ID, List.of(UUID.randomUUID())))
                            .exchange()
                            .returnResult(ApiResponse.class)
                            .getResponseHeaders()
                            .getFirst("X-Request-ID");
                }));
            }
            start.countDown();
        }

        Set<String> unique = new HashSet<>();
        for (var requestId : requestIds) {
            unique.add(requestId.get());
        }
        assertThat(unique).hasSize(requests).doesNotContainNull();
    }
}
