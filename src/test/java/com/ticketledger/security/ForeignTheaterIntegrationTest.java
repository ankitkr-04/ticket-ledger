package com.ticketledger.security;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.SeatPlans;

/**
 * Nothing in a cinema can be read or changed by an admin of another one. Finds all routes below /admin/ by itself. A new
 * route fails here until somebody writes down how to call it, or that it is about no cinema.
 */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class ForeignTheaterIntegrationTest {

    private static final String ADMIN = "/api/v1/admin";

    /** About the caller or about all cinemas. */
    private static final Set<String> WITHOUT_THEATER = Set.of("GET /theaters", "GET /movies", "POST /movies");

    /** All of them belong to cinema B. */
    private static final Map<String, String> IDS_IN_B = Map.of(
            "theaterId", "01937b5c-2222-7000-8000-00000000000b",
            "screenId", "01937b5c-4444-7000-8000-00000000000b",
            "seatTypeId", "01937b5c-5555-7000-8000-00000000000b",
            "showtimeId", "01937b5c-6666-7000-8000-00000000000b",
            "bookingId", "01937b5c-8888-7000-8000-999999999999");

    /** Each would work for an admin of cinema B. A wrong one gets 400, and the test fails. */
    private static final Map<String, Map<String, ?>> BODIES = Map.ofEntries(
            entry("POST /bookings/{bookingId}/refund", Map.of("reason", "The projector is broken")),
            entry("POST /showtimes/{showtimeId}/cancel", Map.of("reason", "TECHNICAL_PROBLEM")),
            entry("PATCH /showtimes/{showtimeId}/status", Map.of("status", "PAUSED", "reason", "Mine")),
            entry("PATCH /theaters/{theaterId}", Map.of("version", 0, "breakMinutes", 5)),
            entry("PUT /theaters/{theaterId}/prices", Map.of("version", 0, "lines", List.of())),
            entry("POST /theaters/{theaterId}/screens", Map.of("name", "Mine")),
            entry("PATCH /screens/{screenId}", Map.of("version", 0, "name", "Mine")),
            entry(
                    "PUT /screens/{screenId}/seat-plan",
                    SeatPlans.plan(0, "01937b5c-5555-7000-8000-00000000000b", "A:1")),
            entry(
                    "POST /screens/{screenId}/showtimes",
                    Map.of(
                            "movieId", "01937b5c-1111-7000-8000-111111111111",
                            "language", "Hindi",
                            "format", "TWO_D",
                            "startTimes",
                                    List.of(Instant.now()
                                            .plus(Duration.ofDays(5))
                                            .toString()))),
            entry("PATCH /showtimes/{showtimeId}", Map.of("version", 0, "language", "Tamil")),
            entry(
                    "PUT /showtimes/{showtimeId}/prices",
                    Map.of(
                            "version",
                            0,
                            "prices",
                            List.of(Map.of(
                                    "seatTypeId",
                                    "01937b5c-5555-7000-8000-00000000000b",
                                    "price",
                                    Map.of("amount", "200.00", "currency", "INR"))))),
            entry("PUT /showtimes/{showtimeId}/blocked-seats", Map.of("version", 0, "seats", List.of("A1"))),
            entry("POST /theaters/{theaterId}/check-ins", Map.of("code", "ABCDEFGHJKMNPQRSTUVWXYZ234")),
            entry("POST /theaters/{theaterId}/seat-types", Map.of("name", "Mine")),
            entry("PATCH /theaters/{theaterId}/seat-types/{seatTypeId}", Map.of("version", 0, "name", "Mine")));

    private static final Pattern VARIABLE = Pattern.compile("\\{(\\w+)}");

    private record Route(HttpMethod method, String path) {

        @Override
        public String toString() {
            return method + " " + path;
        }

        Object body() {
            if (method.equals(HttpMethod.GET) || method.equals(HttpMethod.DELETE)) {
                return null;
            }
            assertThat(BODIES).as("a body for " + this).containsKey(toString());
            return BODIES.get(toString());
        }

        String with(UnaryOperator<String> idOf) {
            return ADMIN
                    + VARIABLE.matcher(path).replaceAll(match -> {
                        assertThat(IDS_IN_B).as("an ID for " + this).containsKey(match.group(1));
                        return idOf.apply(match.group(1));
                    });
        }
    }

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    @Qualifier("requestMappingHandlerMapping") private RequestMappingHandlerMapping mapping;

    @Test
    void foreignIsTheSameAsUnknownAndNothingChanges() {
        var api = new ApiCalls(client);
        String adminOfA = logins.tokenOf("admina@example.com");
        Map<String, String> before = everything();
        List<Route> routes = routes();
        assertThat(routes).hasSizeGreaterThanOrEqualTo(BODIES.size());

        assertThat(routes).allSatisfy(route -> {
            Answer foreign = api.send(route.method(), adminOfA, route.with(IDS_IN_B::get), route.body());
            Answer unknown = api.send(
                    route.method(),
                    adminOfA,
                    route.with(name -> UUID.randomUUID().toString()),
                    route.body());

            assertThat(foreign.status()).as(route + " " + foreign.body()).isEqualTo(404);
            assertThat(foreign.code()).isNotEqualTo("RESOURCE_NOT_FOUND");
            assertThat(withoutIds(foreign)).isEqualTo(withoutIds(unknown));
        });

        assertThat(everything()).containsExactlyInAnyOrderEntriesOf(before);
    }

    /** Otherwise a list here could hide a route that is gone, or one that got an ID since. */
    @Test
    void theListsNameOnlyRoutesThatExist() {
        Set<String> all = allRoutes().stream().map(Route::toString).collect(Collectors.toSet());

        assertThat(all).containsAll(BODIES.keySet()).containsAll(WITHOUT_THEATER);
        assertThat(WITHOUT_THEATER).noneMatch(route -> route.contains("{"));
    }

    private List<Route> routes() {
        return allRoutes().stream()
                .filter(route -> !WITHOUT_THEATER.contains(route.toString()))
                .peek(route -> assertThat(route.path())
                        .as("neither an ID nor an exception")
                        .contains("{"))
                .toList();
    }

    private List<Route> allRoutes() {
        var routes = new ArrayList<Route>();
        mapping.getHandlerMethods()
                .keySet()
                .forEach(info -> info.getPatternValues().stream()
                        .filter(pattern -> pattern.startsWith(ADMIN + "/"))
                        .forEach(pattern -> {
                            assertThat(info.getMethodsCondition().getMethods()).isNotEmpty();
                            info.getMethodsCondition()
                                    .getMethods()
                                    .forEach(method -> routes.add(
                                            new Route(method.asHttpMethod(), pattern.substring(ADMIN.length()))));
                        }));
        assertThat(routes).isNotEmpty();
        return routes;
    }

    /** All rows of each table, apart from the notes about refused tries, and mails, which a job sends. */
    private Map<String, String> everything() {
        return jdbc.queryForList("""
                        SELECT table_name FROM information_schema.tables
                        WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
                          AND table_name NOT IN ('security_events', 'shedlock', 'mails')
                        """, String.class).stream()
                .collect(Collectors.toMap(
                        table -> table,
                        table -> String.valueOf(jdbc.queryForObject(
                                "SELECT string_agg(t::text, '\n' ORDER BY t::text) FROM " + table + " t",
                                String.class))));
    }

    private static String withoutIds(Answer answer) {
        return answer.status()
                + answer.body()
                        .toString()
                        .replaceAll("[0-9a-f]{8}-[0-9a-f-]{27}", "ID")
                        .replaceAll("[0-9a-f]{32}", "ID");
    }
}
