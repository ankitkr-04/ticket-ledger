package com.ticketledger.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.ticketledger.support.AllRows;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/**
 * Nothing in a cinema can be read or changed by an admin of another one. Finds all routes below /admin/ by itself. A new
 * route fails here until somebody writes down how to call it, or that it is about no cinema.
 */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class ForeignTheaterIntegrationTest {

    private static final String ADMIN = "/api/v1/admin/";

    /** About the caller or about all cinemas. */
    private static final Set<String> WITHOUT_THEATER =
            Set.of("GET /api/v1/admin/theaters", "GET /api/v1/admin/movies", "POST /api/v1/admin/movies");

    /** Notes about refused tries, and mails, which a job sends. */
    private static final Set<String> NOTES = Set.of("security_events", "mails");

    /** If the body decides what it does: one of the ways is enough here. */
    private static final Map<String, String> VARIANTS =
            Map.of("PATCH /api/v1/admin/showtimes/{showtimeId}/status", " pause");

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
        Map<String, String> before = AllRows.of(jdbc, NOTES);
        List<String> routes = allRoutes().stream()
                .filter(route -> !WITHOUT_THEATER.contains(route))
                .toList();
        assertThat(routes)
                .hasSizeGreaterThan(20)
                .allSatisfy(route ->
                        assertThat(route).as("neither an ID nor an exception").contains("{"));

        assertThat(routes).allSatisfy(route -> {
            var method = HttpMethod.valueOf(route.substring(0, route.indexOf(' ')));
            String path = route.substring(route.indexOf(' ') + 1);
            Map<String, ?> body = RouteCalls.bodyFor(route + VARIANTS.getOrDefault(route, ""));
            Answer foreign =
                    api.send(method, adminOfA, RouteCalls.path(path, ForeignTheaterIntegrationTest::idInB), body);
            Answer unknown = api.send(
                    method,
                    adminOfA,
                    RouteCalls.path(path, name -> UUID.randomUUID().toString()),
                    body);

            assertThat(foreign.status()).as(route + " " + foreign.body()).isEqualTo(404);
            assertThat(foreign.code()).isNotEqualTo("RESOURCE_NOT_FOUND");
            assertThat(withoutIds(foreign)).isEqualTo(withoutIds(unknown));
        });

        assertThat(AllRows.of(jdbc, NOTES)).containsExactlyInAnyOrderEntriesOf(before);
    }

    /** Otherwise the list here could hide a route that is gone, or one that got an ID since. */
    @Test
    void theListNamesOnlyRoutesThatExist() {
        assertThat(allRoutes()).containsAll(WITHOUT_THEATER);
        assertThat(WITHOUT_THEATER).noneMatch(route -> route.contains("{"));
    }

    private static String idInB(String name) {
        assertThat(RouteCalls.IDS).containsKey(name);
        return RouteCalls.IDS.get(name);
    }

    private List<String> allRoutes() {
        List<String> routes = Route.namesIn(mapping).stream()
                .filter(route -> route.contains(" " + ADMIN))
                .toList();
        assertThat(routes).isNotEmpty().noneMatch(route -> route.startsWith("ANY"));
        return routes;
    }

    private static String withoutIds(Answer answer) {
        return answer.status()
                + answer.body()
                        .toString()
                        .replaceAll("[0-9a-f]{8}-[0-9a-f-]{27}", "ID")
                        .replaceAll("[0-9a-f]{32}", "ID");
    }
}
