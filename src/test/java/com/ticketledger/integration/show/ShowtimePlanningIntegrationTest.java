package com.ticketledger.integration.show;

import static com.ticketledger.support.Cinema.inDays;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.Cinema;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.SeatPlans;

import tools.jackson.databind.JsonNode;

/** Shows from the draft to the sale. */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class ShowtimePlanningIntegrationTest {

    private static final String SEAT_TYPES = "/api/v1/admin/theaters/" + Cinema.THEATER + "/seat-types";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    private Cinema cinema;

    @BeforeEach
    void openCinema() {
        cinema = new Cinema(client, jdbc, logins);
    }

    @Test
    void draftHasCopiesOfSeatsAndPricesThatLaterChangesDoNotTouch() {
        Instant start = inDays(3);
        Answer created = cinema.create(
                DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(start.atOffset(ZoneOffset.ofHoursMinutes(5, 30))));

        assertThat(created.status()).isEqualTo(201);
        JsonNode show = created.body().at("/items/0");
        assertThat(show.propertyNames())
                .containsExactlyInAnyOrder(
                        "id",
                        "screenId",
                        "screen",
                        "movieId",
                        "movie",
                        "language",
                        "format",
                        "startTime",
                        "endTime",
                        "freeAt",
                        "status",
                        "seats",
                        "version");
        assertThat(show.path("startTime").asString()).isEqualTo(start.toString());
        assertThat(show.path("endTime").asString())
                .isEqualTo(start.plus(Duration.ofHours(2)).toString());
        assertThat(show.path("freeAt").asString())
                .isEqualTo(start.plus(Duration.ofMinutes(140)).toString());
        assertThat(show.path("status").asString()).isEqualTo("DRAFT");
        String id = show.path("id").asString();
        Answer before = cinema.read(id);
        assertThat(before.body().path("seatTypes").toString())
                .isEqualTo("[{\"id\":\"" + Cinema.STANDARD + "\",\"name\":\"Standard\","
                        + "\"price\":{\"amount\":\"200.00\",\"currency\":\"INR\"}}]");
        assertThat(before.body().path("rows").toString())
                .isEqualTo(
                        "[{\"name\":\"A\",\"y\":0,\"seats\":["
                                + "{\"number\":1,\"x\":1,\"type\":0,\"status\":\"AVAILABLE\"},"
                                + "{\"number\":2,\"x\":2,\"type\":0,\"status\":\"AVAILABLE\"},"
                                + "{\"number\":3,\"x\":3,\"type\":0,\"status\":\"AVAILABLE\"}]},"
                                + "{\"name\":\"B\",\"y\":1,\"seats\":[{\"number\":1,\"x\":1,\"type\":0,\"status\":\"AVAILABLE\"}]}]");

        assertThat(cinema.savePlan(1, "Z:1").status()).isEqualTo(200);
        cinema.savePrice("999.00");

        assertThat(cinema.read(id).body()).isEqualTo(before.body());
    }

    @Test
    void eachShowTakesThePriceOfItsDayInTheCinema() {
        ZoneId india = ZoneId.of("Asia/Kolkata");
        LocalDate saturday = LocalDate.now(india).plusDays(7).with(TemporalAdjusters.next(DayOfWeek.SATURDAY));
        cinema.savePrices(List.of(
                Map.of("seatTypeId", Cinema.STANDARD, "price", Cinema.inr("200.00")),
                Map.of("seatTypeId", Cinema.STANDARD, "weekdays", List.of("SATURDAY"), "price", Cinema.inr("300.00"))));

        // In UTC, it is Friday evening for both.
        Instant fridayNight = saturday.atStartOfDay(india).minusHours(3).toInstant();
        Instant saturdayNight = saturday.atStartOfDay(india).plusMinutes(15).toInstant();
        Answer created = cinema.create(saturdayNight, fridayNight);

        assertThat(created.status()).isEqualTo(201);
        assertThat(jdbc.queryForList(
                        "SELECT p.amount::text FROM showtime_prices p JOIN showtimes s ON s.id = p.showtime_id ORDER BY s.start_time",
                        String.class))
                .containsExactly("200.00", "300.00");
    }

    @ParameterizedTest
    @CsvSource({"0, false", "139, false", "140, true", "-139, false", "-140, true"})
    void nextShowBeginsAfterTheBreak(int minutesLater, boolean possible) {
        Instant start = inDays(3);
        cinema.draft(start);

        Instant other = start.plus(Duration.ofMinutes(minutesLater));
        Answer answer = cinema.create(inDays(9), other);

        assertThat(answer.status()).isEqualTo(possible ? 201 : 409);
        if (!possible) {
            assertThat(answer.code()).isEqualTo("SHOWTIMES_OVERLAP");
            assertThat(answer.body().at("/context/startTime").asString()).isEqualTo(other.toString());
        }
        assertThat(count("showtimes WHERE screen_id = '" + Cinema.SCREEN + "'"))
                .as("all or none")
                .isEqualTo(possible ? 3 : 1);
    }

    @Test
    void startTimesOfOneRequestMayNotOverlapEither() {
        Instant start = inDays(3);

        Answer answer = cinema.create(start, start.plusSeconds(60));

        assertThat(answer.code()).isEqualTo("SHOWTIMES_OVERLAP");
        assertThat(answer.body().at("/context/startTime").asString())
                .isEqualTo(start.plusSeconds(60).toString());
        assertThat(count("seats")).isZero();
    }

    @Test
    void startIsInTheFutureAndNotTooFarAhead() {
        for (Instant start : List.of(Instant.now().minusSeconds(60), inDays(367))) {
            Answer answer = cinema.create(inDays(2), start);
            assertThat(answer.code()).isEqualTo("INVALID_START_TIME");
            assertThat(answer.body().at("/context/startTimes").size()).isEqualTo(1);
        }
        assertThat(cinema.create("2027-01-10T18:30:00").code())
                .as("without an offset")
                .isEqualTo("MALFORMED_REQUEST");
        assertThat(cinema.create().code()).isEqualTo("INVALID_REQUEST");
        assertThat(cinema.create(Collections.nCopies(51, inDays(2)).toArray()).code())
                .isEqualTo("INVALID_REQUEST");
    }

    @Test
    void screenNeedsAPlanAndTheMovieMustExist() {
        jdbc.update("DELETE FROM screen_seats");
        assertThat(cinema.create(inDays(2)).code()).isEqualTo("SCREEN_WITHOUT_SEATS");

        jdbc.update("UPDATE movies SET deleted_at = now()");
        assertThat(cinema.create(inDays(2)).code()).isEqualTo("MOVIE_NOT_FOUND");
    }

    @Test
    void draftGoesOnSaleOnlyWithAPriceForEachSeatType() {
        cinema.savePrices(List.of());
        String show = cinema.draft(inDays(2));
        assertThat(cinema.read(show).body().at("/seatTypes/0").has("price")).isFalse();

        Answer refused = cinema.startSale(show);
        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.code()).isEqualTo("PRICE_MISSING");
        assertThat(refused.body().path("context").toString())
                .isEqualTo("{\"seatTypes\":[{\"id\":\"" + Cinema.STANDARD + "\",\"name\":\"Standard\"}]}");
        assertThat(cinema.book(show, "A1").code()).as("a draft").isEqualTo("SHOWTIME_NOT_FOUND");

        assertThat(cinema.reprice(show, 0, "180.00").status()).isEqualTo(200);
        assertThat(cinema.startSale(show).status()).isEqualTo(200);
        assertThat(cinema.startSale(show).code()).isEqualTo("SHOWTIME_NOT_DRAFT");
        assertThat(cinema.book(show, "A1").body().at("/total/amount").asString())
                .isEqualTo("180.00");
    }

    @Test
    void statusTakesOnlyTheStepsThatExist() {
        String show = cinema.draft(inDays(2));
        Map<String, String> pause = Map.of("status", "PAUSED", "reason", "Projector");

        Answer pausedDraft = cinema.patch(show + "/status", pause);
        assertThat(pausedDraft.status()).isEqualTo(409);
        assertThat(pausedDraft.code()).isEqualTo("SHOWTIME_CLOSED");
        assertThat(cinema.patch(show + "/status", Map.of("status", "DRAFT")).code())
                .isEqualTo("INVALID_STATUS_TRANSITION");

        assertThat(cinema.startSale(show).status()).isEqualTo(200);
        Answer withoutReason = cinema.patch(show + "/status", Map.of("status", "PAUSED"));
        assertThat(withoutReason.code()).isEqualTo("INVALID_REQUEST");
        assertThat(withoutReason.body().path("errors").toString())
                .isEqualTo("[{\"field\":\"reason\",\"message\":\"Reason is required\"}]");
        assertThat(cinema.patch(show + "/status", pause).status()).isEqualTo(200);
        assertThat(cinema.startSale(show).status()).as("a pause can end").isEqualTo(200);
        assertThat(cinema.startSale(show).code()).isEqualTo("SHOWTIME_NOT_DRAFT");
    }

    @Test
    void pausedShowGoesOnWithTheChecksOfANewOne() {
        String show = cinema.onSale(inDays(2));
        cinema.book(show, "A1");
        assertThat(cinema.patch(show + "/status", Map.of("status", "PAUSED", "reason", "Projector"))
                        .status())
                .isEqualTo(200);
        jdbc.update("DELETE FROM showtime_prices WHERE showtime_id = ?::uuid", show);

        assertThat(cinema.startSale(show).code()).isEqualTo("PRICE_MISSING");
        assertThat(cinema.reprice(show, cinema.read(show).version(), "180.00").status())
                .isEqualTo(200);
        assertThat(cinema.book(show, "A1").code()).isEqualTo("SHOWTIME_CLOSED");
        assertThat(cinema.startSale(show).body().path("status").asString()).isEqualTo("ACTIVE");

        assertThat(cinema.book(show, "A1").status()).isEqualTo(201);
        assertThat(jdbc.queryForList("""
                        SELECT concat_ws(' ', action, details #>> '{before,status}', details #>> '{after,status}')
                        FROM admin_audit_log WHERE showtime_id = ?::uuid AND action IN ('START_SALE', 'RESUME_SHOWTIME')
                        ORDER BY id
                        """, String.class, show))
                .containsExactly("START_SALE DRAFT ACTIVE", "RESUME_SHOWTIME PAUSED ACTIVE");
    }

    @Test
    void pausedShowThatHasBegunStaysPaused() {
        String show = cinema.onSale(inDays(2));
        cinema.patch(show + "/status", Map.of("status", "PAUSED", "reason", "Projector"));
        jdbc.update("UPDATE showtimes SET start_time = now() - interval '1 minute' WHERE id = ?::uuid", show);

        assertThat(cinema.startSale(show).code()).isEqualTo("SHOWTIME_STARTED");
        assertThat(cinema.read(show).body().path("status").asString()).isEqualTo("PAUSED");
    }

    /** The first answer was lost on its way. */
    @Test
    void startOfTheSaleCanBeRepeatedWithTheSameKey() {
        String show = cinema.draft(inDays(2));
        String key = UUID.randomUUID().toString();

        assertThat(startSaleWith(key, show)).isEqualTo(200);
        assertThat(startSaleWith(key, show)).isEqualTo(200);
        assertThat(startSaleWith(key, cinema.draft(inDays(3))))
                .as("for another show")
                .isEqualTo(422);
        assertThat(count("admin_audit_log WHERE action = 'START_SALE'")).isEqualTo(1);
    }

    @Test
    void draftThatHasBegunCannotGoOnSale() {
        String show = cinema.draft(inDays(2));
        jdbc.update("UPDATE showtimes SET start_time = now() - interval '1 minute' WHERE id = ?::uuid", show);

        assertThat(cinema.startSale(show).code()).isEqualTo("SHOWTIME_STARTED");
        assertThat(cinema.patch(show, Map.of("version", 0, "language", "Tamil")).code())
                .isEqualTo("SHOWTIME_STARTED");
    }

    @Test
    void showMovesWhileNobodyHasBookedAndKeepsItsPrices() {
        String longMovie = jdbc.queryForObject(
                "INSERT INTO movies (title, duration_minutes) VALUES ('Long', 200) RETURNING id::text", String.class);
        String show = cinema.onSale(inDays(2));
        long version = cinema.read(show).version();
        cinema.savePrice("999.00");
        Instant start = inDays(4);

        Answer moved = cinema.patch(
                show,
                Map.of("version", version, "movieId", longMovie, "startTime", start.toString(), "format", "THREE_D"));

        assertThat(moved.status()).isEqualTo(200);
        assertThat(moved.body().path("endTime").asString())
                .isEqualTo(start.plus(Duration.ofMinutes(200)).toString());
        assertThat(moved.body().path("freeAt").asString())
                .isEqualTo(start.plus(Duration.ofMinutes(220)).toString());
        assertThat(moved.body().path("format").asString()).isEqualTo("THREE_D");
        assertThat(moved.body().path("language").asString()).isEqualTo("Hindi");
        assertThat(cinema.read(show).body().at("/seatTypes/0/price/amount").asString())
                .isEqualTo("200.00");
        assertThat(cinema.patch(show, Map.of("version", version, "language", "Tamil"))
                        .code())
                .isEqualTo("VERSION_OUTDATED");

        cinema.draft(inDays(6));
        Answer overlapping = cinema.patch(
                show, Map.of("version", moved.version(), "startTime", inDays(6).toString()));
        assertThat(overlapping.code()).isEqualTo("SHOWTIMES_OVERLAP");
        assertThat(cinema.patch(
                                show,
                                Map.of(
                                        "version",
                                        moved.version(),
                                        "startTime",
                                        inDays(400).toString()))
                        .code())
                .isEqualTo("INVALID_START_TIME");
    }

    /** A hold that has ended was a promise too, and its late payment must find the same show. */
    @ParameterizedTest
    @ValueSource(strings = {"HELD", "EXPIRED", "CONFIRMED", "REFUNDED"})
    void showWithABookingStaysAsItIs(String status) {
        String show = cinema.onSale(inDays(2));
        Cinema.require(201, cinema.book(show, "A1"));
        jdbc.update("UPDATE bookings SET status = ?::booking_status", status);
        if (!"HELD".equals(status)) {
            jdbc.update("UPDATE seats SET status = 'AVAILABLE'");
        }
        long version = cinema.read(show).version();

        Answer moved = cinema.patch(
                show, Map.of("version", version, "startTime", inDays(4).toString()));

        assertThat(moved.status()).isEqualTo(409);
        assertThat(moved.code()).isEqualTo("SHOWTIME_HAS_BOOKINGS");
        assertThat(cinema.delete(show).code()).isEqualTo("SHOWTIME_HAS_BOOKINGS");
    }

    /** It says nothing about the show that somebody has booked. */
    @Test
    void holdTimeOfAShowChangesAlsoAfterABookingAndCountsForNewHolds() {
        String show = cinema.onSale(inDays(2));
        String first = Cinema.require(201, cinema.book(show, "A1"))
                .body()
                .path("bookingId")
                .asString();

        Answer changed = cinema.patch(show, Map.of("version", cinema.read(show).version(), "holdMinutes", 5));

        assertThat(changed.status()).isEqualTo(200);
        assertThat(changed.body().path("holdMinutes").asInt()).isEqualTo(5);
        assertThat(cinema.read(show).body().path("holdMinutes").asInt()).isEqualTo(5);
        assertThat(jdbc.queryForObject(
                        "SELECT details -> 'after' ->> 'holdMinutes' FROM admin_audit_log WHERE action = 'CHANGE_SHOWTIME'",
                        String.class))
                .isEqualTo("5");
        Answer second = Cinema.require(201, cinema.bookAs(cinema.otherCustomer(), show, "A2"));
        assertThat(Instant.parse(second.body().path("expiresAt").asString()))
                .isBetween(Instant.now().plusSeconds(4 * 60), Instant.now().plusSeconds(5 * 60));
        assertThat(jdbc.queryForObject(
                        "SELECT locked_until > now() + interval '6 minutes' FROM bookings WHERE id = ?::uuid",
                        Boolean.class,
                        first))
                .isTrue();

        Map<String, Object> toTheDefault = new HashMap<>();
        toTheDefault.put("version", changed.version());
        toTheDefault.put("holdMinutes", null);
        Answer emptied = Cinema.require(200, cinema.patch(show, toTheDefault));
        assertThat(emptied.body().has("holdMinutes")).isFalse();

        Answer withTheLanguage =
                cinema.patch(show, Map.of("version", emptied.version(), "holdMinutes", 6, "language", "Tamil"));
        assertThat(withTheLanguage.code()).isEqualTo("SHOWTIME_HAS_BOOKINGS");
        assertThat(cinema.read(show).body().has("holdMinutes")).isFalse();
    }

    @Test
    void holdTimeIsPlannedWithTheShowAndHasLimits() {
        Map<String, Object> plan = new HashMap<>(Map.of(
                "movieId",
                Cinema.MOVIE,
                "language",
                "Hindi",
                "format",
                "TWO_D",
                "startTimes",
                List.of(inDays(2).toString())));
        String path = "/api/v1/admin/screens/" + Cinema.SCREEN + "/showtimes";
        for (int minutes : List.of(4, 16, -1)) {
            plan.put("holdMinutes", minutes);
            Answer refused = api().post(adminToken(), path, plan);
            assertThat(refused.code()).isEqualTo("INVALID_REQUEST");
            assertThat(refused.body().at("/errors/0/field").asString()).isEqualTo("holdMinutes");
            assertThat(refused.body().at("/errors/0/message").asString()).contains("5 to 15 minutes");
            assertThat(refused.body().has("context")).isFalse();
        }
        plan.put("holdMinutes", 15);

        Answer created = Cinema.require(201, api().post(adminToken(), path, plan));

        assertThat(created.body().at("/items/0/holdMinutes").asInt()).isEqualTo(15);
        String show = created.body().at("/items/0/id").asString();
        assertThat(cinema.patch(show, Map.of("version", 0, "holdMinutes", 16)).code())
                .isEqualTo("INVALID_REQUEST");
    }

    @Test
    void deletedShowIsGoneAndItsScreenIsFree() {
        Instant start = inDays(2);
        String show = cinema.onSale(start);

        assertThat(cinema.delete(show).status()).isEqualTo(204);

        assertThat(cinema.read(show).code()).isEqualTo("SHOWTIME_NOT_FOUND");
        assertThat(cinema.delete(show).code()).isEqualTo("SHOWTIME_NOT_FOUND");
        assertThat(cinema.create(start).status()).isEqualTo(201);
    }

    /** The price told is the price paid. */
    @Test
    void newPriceCountsForNewHoldsOnly() {
        String show = cinema.onSale(inDays(2));
        Answer before = Cinema.require(201, cinema.book(show, "A1"));

        assertThat(cinema.reprice(show, cinema.read(show).version(), "350.00").status())
                .isEqualTo(200);

        Answer after = Cinema.require(201, cinema.bookAs(cinema.otherCustomer(), show, "A2"));
        assertThat(before.body().at("/total/amount").asString()).isEqualTo("200.00");
        assertThat(after.body().at("/total/amount").asString()).isEqualTo("350.00");
        assertThat(jdbc.queryForList(
                        "SELECT p.amount::text FROM payments p JOIN bookings b ON b.id = p.booking_id WHERE b.showtime_id = ?::uuid ORDER BY p.id",
                        String.class,
                        show))
                .containsExactly("200.00", "350.00");
        assertThat(jdbc.queryForObject(
                        "SELECT details::text FROM admin_audit_log WHERE action = 'CHANGE_SHOWTIME_PRICES'",
                        String.class))
                .contains("\"200.00\"", "\"350.00\"", "\"Standard\"");
    }

    /** An old show keeps the type that was deleted, and the other type can have its name since. */
    @Test
    void priceChangeIsLoggedAlsoIfTwoSeatTypesHaveTheSameName() {
        String gold = Cinema.require(201, api().post(adminToken(), SEAT_TYPES, Map.of("name", "Gold")))
                .id();
        Cinema.require(200, savePlan(1, List.of(Cinema.STANDARD, gold)));
        cinema.savePrices(List.of(price(Cinema.STANDARD, "200.00"), price(gold, "500.00")));
        String show = cinema.onSale(inDays(2));
        cinema.savePrice("200.00");
        Cinema.require(200, savePlan(2, List.of(Cinema.STANDARD)));
        Cinema.require(204, api().delete(adminToken(), SEAT_TYPES + "/" + gold));
        Cinema.require(
                200,
                api().patch(adminToken(), SEAT_TYPES + "/" + Cinema.STANDARD, Map.of("version", 0, "name", "Gold")));

        Cinema.require(
                200,
                api().put(
                                adminToken(),
                                "/api/v1/admin/showtimes/" + show + "/prices",
                                Map.of(
                                        "version",
                                        cinema.read(show).version(),
                                        "prices",
                                        List.of(price(gold, "500.00"), price(Cinema.STANDARD, "100.00")))));

        String logged = "SELECT jsonb_path_query_array(details, ?::jsonpath)::text FROM admin_audit_log"
                + " WHERE action = 'CHANGE_SHOWTIME_PRICES'";
        assertThat(jdbc.queryForList(logged, String.class, "$.before[*].price.amount"))
                .containsExactly("[\"200.00\", \"500.00\"]");
        assertThat(jdbc.queryForList(logged, String.class, "$.after[*].price.amount"))
                .containsExactly("[\"100.00\", \"500.00\"]");
        assertThat(jdbc.queryForList(logged, String.class, "$.after[*].seatTypeId"))
                .containsExactly("[\"" + Cinema.STANDARD + "\", \"" + gold + "\"]");
        assertThat(jdbc.queryForList(logged, String.class, "$.after[*].name")).containsExactly("[\"Gold\", \"Gold\"]");
    }

    @Test
    void pricesNameExactlyTheSeatTypesOfTheShow() {
        String show = cinema.draft(inDays(2));
        String other = UUID.randomUUID().toString();
        String path = show + "/prices";

        Answer wrong = api().put(
                        adminToken(),
                        "/api/v1/admin/showtimes/" + path,
                        Map.of(
                                "version",
                                0,
                                "prices",
                                List.of(Map.of("seatTypeId", other, "price", Cinema.inr("0.10")))));
        assertThat(wrong.code()).isEqualTo("INVALID_PRICES");
        assertThat(wrong.body().path("context").toString())
                .contains(
                        "\"missing\":[{\"id\":\"" + Cinema.STANDARD + "\",\"name\":\"Standard\"}]",
                        "\"unknownId\":[\"prices[0]\"]",
                        "\"priceNotAllowed\":[\"prices[0]\"]");

        Answer twice = api().put(
                        adminToken(),
                        "/api/v1/admin/showtimes/" + path,
                        Map.of(
                                "version",
                                0,
                                "prices",
                                List.of(
                                        Map.of("seatTypeId", Cinema.STANDARD, "price", Cinema.inr("100")),
                                        Map.of("seatTypeId", Cinema.STANDARD, "price", Cinema.inr("110")))));
        assertThat(twice.body().path("context").toString()).isEqualTo("{\"twice\":[\"prices[1]\"]}");
        assertThat(cinema.reprice(show, 7, "100").code()).isEqualTo("VERSION_OUTDATED");
    }

    @Test
    void showsAreListedByStartInPagesWithTheNumbersOfSeats() {
        String first = cinema.onSale(inDays(1));
        cinema.book(first, "A1");
        cinema.block(first, "B1", "A3");
        jdbc.update("""
                INSERT INTO showtimes (movie_id, screen_id, start_time, end_time, free_at, language, format, status)
                SELECT ?::uuid, ?::uuid, t, t + interval '1 hour', t + interval '1 hour', 'Hindi', 'TWO_D', 'PAUSED'
                FROM generate_series(now() + interval '5 days', now() + interval '105 days', interval '1 day') t
                """, Cinema.MOVIE, Cinema.SCREEN);
        String path = "/api/v1/admin/theaters/" + Cinema.THEATER + "/showtimes";

        Answer page = api().get(adminToken(), path);
        assertThat(page.body().path("items").size()).isEqualTo(100);
        assertThat(page.body().at("/items/0/seats").toString())
                .isEqualTo("{\"free\":1,\"held\":1,\"sold\":0,\"blocked\":2}");
        Answer rest = api().get(
                        adminToken(),
                        path + "?cursor=" + page.body().path("nextCursor").asString());
        assertThat(rest.body().path("items").size()).isEqualTo(2);
        assertThat(rest.body().has("nextCursor")).isFalse();
        List<String> starts = Stream.of(page, rest)
                .flatMap(answer -> answer.body().path("items").valueStream())
                .map(show -> show.path("startTime").asString())
                .toList();
        assertThat(starts).doesNotHaveDuplicates();
        assertThat(starts.stream().map(Instant::parse)).isSorted();

        Answer one = api().get(adminToken(), path + "?from=" + inDays(0) + "&to=" + inDays(2));
        assertThat(one.body().path("items").size()).isEqualTo(1);
        for (String wrong : List.of("?cursor=x", "?cursor=2027-01-10T00:00:00Z_x", "?from=today")) {
            assertThat(api().get(adminToken(), path + wrong).status()).as(wrong).isEqualTo(400);
        }
    }

    /** One seat of each type. */
    private Answer savePlan(long version, List<String> types) {
        List<Map<String, Object>> seats = IntStream.range(0, types.size())
                .mapToObj(type -> SeatPlans.seat(type + 1, type + 1, type))
                .toList();
        return api().put(
                        adminToken(),
                        "/api/v1/admin/screens/" + Cinema.SCREEN + "/seat-plan",
                        Map.of(
                                "version",
                                version,
                                "seatTypes",
                                types.stream().map(id -> Map.of("id", id)).toList(),
                                "rows",
                                List.of(SeatPlans.row("A", 0, seats))));
    }

    private static Map<String, Object> price(String seatType, String amount) {
        return Map.of("seatTypeId", seatType, "price", Cinema.inr(amount));
    }

    private int startSaleWith(String key, String show) {
        return client.patch()
                .uri("/api/v1/admin/showtimes/{id}/status", show)
                .header("Authorization", "Bearer " + adminToken())
                .header("Idempotency-Key", key)
                .body(Map.of("status", "ACTIVE"))
                .exchange()
                .returnResult(Void.class)
                .getStatus()
                .value();
    }

    private ApiCalls api() {
        return new ApiCalls(client);
    }

    private String adminToken() {
        return logins.tokenOf("admina@example.com");
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }
}
