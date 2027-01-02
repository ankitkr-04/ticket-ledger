package com.ticketledger.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.function.Predicate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.security.Route.Who;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** Paths beside the routes, and logins that lack a code of the app. Who may call which route: {@link RouteTable}. */
@IntegrationTest
class EndpointAccessIntegrationTest {

    private static final String ID = "01937b5c-4444-7000-8000-00000000dead";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    private ApiCalls api;

    @BeforeEach
    void createOneUserOfEachRole() {
        api = new ApiCalls(client);
        for (String role : List.of("CUSTOMER", "ADMIN", "OWNER")) {
            jdbc.update(
                    "INSERT INTO users (email, password_hash, role) VALUES (?, 'unused', ?::user_role)", role, role);
        }
    }

    /** 404 while there is no such endpoint or no such row. A token that is no good must not disturb either. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "/cities",
                "/theaters",
                "/theaters/" + ID,
                "/movies",
                "/movies/" + ID,
                "/showtimes",
                "/showtimes/" + ID,
                "/showtimes/" + ID + "/seats",
                "/showtimes/" + ID + "/seats/taken"
            })
    void whatEverybodyMaySeeIsOnlyOpenForReading(String path) {
        assertThat(api.get(null, "/api/v1" + path).status()).isNotIn(401, 403);
        assertThat(api.get("not-a-token", "/api/v1" + path).status()).isNotIn(401, 403);
        for (HttpMethod method : List.of(HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE)) {
            assertThat(api.send(method, null, "/api/v1" + path, null).status())
                    .as("%s", method)
                    .isEqualTo(401);
        }
    }

    /** HEAD is GET without the body. Whoever may not read the one may not ask for the other. */
    @Test
    void headIsOpenExactlyWhereReadingIs() {
        assertThat(routes(route -> route.method().equals(HttpMethod.GET)))
                .hasSizeGreaterThan(20)
                .allSatisfy(route -> {
                    boolean isPublic = route.who() == Who.EVERYBODY;
                    String path = RouteCalls.path(route.path());
                    assertThat(api.send(HttpMethod.HEAD, null, path, null).status() == 401)
                            .isNotEqualTo(isPublic);
                });
        assertThat(api.send(HttpMethod.HEAD, null, "/api/v1/theaters", null).status())
                .isEqualTo(200);
        assertThat(api.send(HttpMethod.HEAD, null, "/api/v1/theaters/" + ID + "/screens", null)
                        .status())
                .isEqualTo(401);
    }

    /** What is added there later is closed until somebody opens it. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "/cities/Pune",
                "/theaters/" + ID + "/screens",
                "/movies/" + ID + "/reviews",
                "/showtimes/" + ID + "/bookings",
                "/showtimes/" + ID + "/seats/held",
                "/showtimes/" + ID + "/seats/taken/names"
            })
    void pathsBesideThePublicOnesNeedAToken(String path) {
        assertThat(api.get(null, "/api/v1" + path).status()).isEqualTo(401);
    }

    /** The routes that exist are in RouteTableIntegrationTest. */
    @Test
    void pathsWithoutAnEndpointAreClosedToo() {
        String customer = logins.tokenOf("CUSTOMER");
        String admin = logins.tokenOf("ADMIN");

        assertThat(api.get(null, "/api/v1/forgotten").status()).isEqualTo(401);
        assertThat(api.get(null, "/error").status()).isEqualTo(401);
        assertThat(api.get(customer, "/api/v1/admin/forgotten").status()).isEqualTo(403);
        assertThat(api.get(customer, "/api/v1/owner/forgotten").status()).isEqualTo(403);
        assertThat(api.get(admin, "/api/v1/owner/forgotten").status()).isEqualTo(403);
    }

    @Test
    void ownerMayOpenBoth() {
        String owner = logins.tokenOf("OWNER");

        assertThat(api.get(owner, "/api/v1/owner/admins").status()).isEqualTo(200);
        assertThat(api.get(owner, "/api/v1/admin/forgotten").status()).isEqualTo(404);
    }

    /** The password alone opens nothing, also no endpoint that is added later. */
    @Test
    void loginWithoutTheCodeOfTheAppOpensOnlyTheCodeAndTheLogout() {
        List<String> open = List.of("/api/v1/auth/second-factor", "/api/v1/auth/logout");

        for (String role : List.of("CUSTOMER", "ADMIN", "OWNER")) {
            String token = logins.tokenOf(role);
            jdbc.update("UPDATE sessions SET second_factor_at = NULL, half_open = TRUE");

            assertThat(routes(route -> route.who() != Who.EVERYBODY && !open.contains(route.path())))
                    .hasSizeGreaterThan(20)
                    .allSatisfy(route -> assertThat(refusal(route, token)).isEqualTo("SECOND_FACTOR_REQUIRED"));
            assertThat(api.get(token, "/api/v1/forgotten").code())
                    .as("a path without an endpoint")
                    .isEqualTo("SECOND_FACTOR_REQUIRED");
            assertThat(api.post(token, open.getLast(), null).status()).isEqualTo(204);
        }
    }

    @Test
    void workOfAdminsNeedsAnAppThatWasShown() {
        for (String role : List.of("ADMIN", "OWNER")) {
            String token = logins.tokenOf(role);
            List<Route> work = routes(route -> route.who() == Who.ADMIN
                    || route.who() == Who.ADMIN_OF_THE_CINEMA
                    || (role.equals("OWNER") && route.who() == Who.OWNER));

            jdbc.update("UPDATE sessions SET second_factor_at = NULL");
            assertThat(work)
                    .isNotEmpty()
                    .allSatisfy(route -> assertThat(refusal(route, token)).isEqualTo("SECOND_FACTOR_REQUIRED"));

            jdbc.update("DELETE FROM authenticators");
            assertThat(work)
                    .allSatisfy(route -> assertThat(refusal(route, token)).isEqualTo("SECOND_FACTOR_SETUP_REQUIRED"));
            jdbc.update("UPDATE sessions SET second_factor_at = now()");
            assertThat(work)
                    .as("an app that is gone")
                    .allSatisfy(route -> assertThat(refusal(route, token)).isEqualTo("SECOND_FACTOR_SETUP_REQUIRED"));
            assertThat(api.get(token, "/api/v1/auth/sessions").status())
                    .as("no work of an admin")
                    .isEqualTo(200);
        }
    }

    private String refusal(Route route, String token) {
        var answer = api.send(route.method(), token, RouteCalls.path(route.path()), null);
        assertThat(answer.status()).isEqualTo(403);
        return answer.code();
    }

    private static List<Route> routes(Predicate<Route> wanted) {
        return RouteTable.ROUTES.stream().filter(wanted).toList();
    }
}
