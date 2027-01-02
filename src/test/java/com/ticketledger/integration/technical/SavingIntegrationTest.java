package com.ticketledger.integration.technical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.EntityType;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Persistable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.ticketledger.domain.entity.IdempotencyKey;
import com.ticketledger.domain.entity.Movie;
import com.ticketledger.domain.entity.WebhookEvent;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.repository.MovieRepository;
import com.ticketledger.dto.booking.BookingResponse;
import com.ticketledger.dto.booking.CreateBookingRequest;
import com.ticketledger.dto.common.Money;
import com.ticketledger.dto.payment.PaymentWebhookRequest;
import com.ticketledger.service.booking.BookingCreationService;
import com.ticketledger.service.booking.BookingExpirationService;
import com.ticketledger.service.booking.BookingPaymentService;
import com.ticketledger.support.Cinema;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.SqlOfThisThread;

/** How many statements it takes while seats are locked. */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class SavingIntegrationTest {

    private static final BigDecimal PRICE = new BigDecimal("200.00");
    /** A search for a row that cannot be there yet. */
    private static final Pattern SEARCH_BY_ID = Pattern.compile(
            "select .* from (bookings|payments) \\w+ where \\w+\\.id=\\?|select .* from booking_seats \\w+ where .*");

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    private MovieRepository movies;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private BookingCreationService creation;

    @Autowired
    private BookingPaymentService payments;

    @Autowired
    private BookingExpirationService expiration;

    private Cinema cinema;
    private String show;

    @BeforeEach
    void putOnSale() {
        // The theatre of a booking is remembered for each request.
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        cinema = new Cinema(client, jdbc, logins);
        Cinema.require(200, cinema.savePlan(1, "A:1,2,3,4,5,6,7,8,9,10", "B:1,2,3,4,5,6,7,8,9,10"));
        show = cinema.onSale(Cinema.inDays(2));
        book(seats("B", 1)); // The first one of an application also prepares things that later ones do not need.
    }

    @AfterEach
    void endRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void bookingTenSeatsTakesAsManyStatementsAsBookingOne() {
        List<String> one = SqlOfThisThread.during(() -> book(seats("A", 1)));
        jdbc.update("UPDATE seats SET status = 'AVAILABLE'");
        jdbc.update("UPDATE booking_seats SET released_at = now()");
        List<String> ten = SqlOfThisThread.during(() -> book(seats("A", 10)));

        assertThat(ten).noneMatch(sql -> SEARCH_BY_ID.matcher(sql).matches());
        assertSameNumber(ten, one, 18);
    }

    @Test
    void confirmingTenSeatsTakesAsManyStatementsAsConfirmingOne() {
        BookingResponse small = book(seats("B", 2).subList(1, 2));
        BookingResponse big = book(seats("A", 10));

        List<String> one = SqlOfThisThread.during(() -> pay(small));
        List<String> ten = SqlOfThisThread.during(() -> pay(big));

        assertSameNumber(ten, one, 16);
        assertThat(jdbc.queryForObject(
                        "SELECT count(DISTINCT ticket_code) FROM booking_seats WHERE booking_id = ?",
                        Integer.class,
                        big.bookingId()))
                .isEqualTo(10);
        assertSeatsAreLockedTogether(ten);
    }

    @Test
    void releasingTenSeatsTakesAsManyStatementsAsReleasingOne() {
        BookingResponse small = book(seats("B", 2).subList(1, 2));
        BookingResponse big = book(seats("A", 10));
        jdbc.update("UPDATE bookings SET locked_until = now() - interval '1 minute'");

        List<String> one = SqlOfThisThread.during(() -> expiration.expireBooking(small.bookingId()));
        List<String> ten = SqlOfThisThread.during(() -> expiration.expireBooking(big.bookingId()));

        assertSameNumber(ten, one, 8);
        assertSeatsAreLockedTogether(ten);
    }

    @Test
    void everyEntityThatWeSaveKnowsThatItIsNew() {
        // These two are only inserted with SQL, because two servers can have the same one at the same moment.
        assertThat(entityManagerFactory.getMetamodel().getEntities())
                .extracting(EntityType::getJavaType)
                .filteredOn(type -> type != IdempotencyKey.class && type != WebhookEvent.class)
                .isNotEmpty()
                .allMatch(Persistable.class::isAssignableFrom);
    }

    @Test
    void ofTwoPeopleWhoChangeOneRowTheSecondIsRefused() {
        UUID id = UUID.fromString(Cinema.MOVIE);
        Movie first = movies.findById(id).orElseThrow();
        Movie second = movies.findById(id).orElseThrow();
        first.setTitle("First");
        second.setTitle("Second");

        movies.save(first);

        assertThatThrownBy(() -> movies.save(second)).isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(movies.findById(id).orElseThrow().getTitle()).isEqualTo("First");
    }

    @Test
    void savingANewObjectNeverReplacesARow() {
        var copy = new Movie();
        copy.setId(UUID.fromString(Cinema.MOVIE));
        copy.setTitle("Another movie");
        copy.setDurationMinutes(90);

        assertThatThrownBy(() -> movies.save(copy)).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static void assertSameNumber(List<String> ten, List<String> one, int atMost) {
        assertThat(ten)
                .as("%d instead of %d:%n%s", ten.size(), one.size(), String.join("\n", ten))
                .hasSameSizeAs(one)
                .hasSizeLessThanOrEqualTo(atMost);
    }

    private static void assertSeatsAreLockedTogether(List<String> statements) {
        assertThat(statements)
                .filteredOn(sql ->
                        Pattern.compile("(?s).*from\\s+seats\\b.*").matcher(sql).matches())
                .singleElement()
                .asString()
                .containsPattern("(?s)order by\\s+\\w+\\.id\\s+for no key update");
    }

    private static List<String> seats(String row, int count) {
        return IntStream.rangeClosed(1, count).mapToObj(number -> row + number).toList();
    }

    private BookingResponse book(List<String> seats) {
        UUID customer = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users (id, email, password_hash, role) VALUES (?, ?, 'unused', 'CUSTOMER')",
                customer,
                customer + "@example.com");
        var total = new Money(PRICE.multiply(BigDecimal.valueOf(seats.size())), "INR");
        var request = new CreateBookingRequest(
                UUID.fromString(show),
                new ArrayList<>(seats),
                new CreateBookingRequest.Expected(total, Cinema.inDays(2)));
        return creation.createBooking(request, customer, UUID.randomUUID());
    }

    private void pay(BookingResponse booking) {
        payments.processPaymentWebhook(new PaymentWebhookRequest(
                booking.payment().paymentId(),
                PaymentStatus.SUCCESS,
                PaymentProvider.STRIPE,
                "pi_" + booking.payment().paymentId(),
                booking.total(),
                null));
    }
}
