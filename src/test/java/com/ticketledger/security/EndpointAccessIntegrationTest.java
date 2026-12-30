package com.ticketledger.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** Goes through all endpoints that the application has, so a new one is checked without a change here. */
@IntegrationTest
class EndpointAccessIntegrationTest {

    private static final String ID = "01937b5c-4444-7000-8000-00000000dead";

    private record Endpoint(HttpMethod method, String path) {}

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    @Qualifier("requestMappingHandlerMapping") private RequestMappingHandlerMapping mapping;

    private ApiCalls api;

    @BeforeEach
    void createOneUserOfEachRole() {
        api = new ApiCalls(client);
        for (String role : List.of("CUSTOMER", "ADMIN", "OWNER")) {
            jdbc.update(
                    "INSERT INTO users (email, password_hash, role) VALUES (?, 'unused', ?::user_role)", role, role);
        }
    }

    @Test
    void everythingThatIsNotPublicNeedsAToken() {
        List<Endpoint> closed = endpoints(path -> true).stream()
                .filter(endpoint -> !isPublic(endpoint))
                .toList();

        assertThat(closed)
                .hasSizeGreaterThan(5)
                .allSatisfy(endpoint -> assertThat(status(endpoint, null)).isEqualTo(401));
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

    @Test
    void adminPathsAreClosedForCustomers() {
        String customer = logins.tokenOf("CUSTOMER");

        assertThat(endpoints(path -> path.startsWith("/api/v1/admin/")))
                .isNotEmpty()
                .allSatisfy(endpoint -> assertThat(status(endpoint, customer)).isEqualTo(403));
        assertThat(api.get(customer, "/api/v1/admin/forgotten").status())
                .as("a path without an endpoint")
                .isEqualTo(403);
    }

    @Test
    void ownerPathsAreClosedForCustomersAndAdmins() {
        String customer = logins.tokenOf("CUSTOMER");
        String admin = logins.tokenOf("ADMIN");

        assertThat(endpoints(path -> path.startsWith("/api/v1/owner/")))
                .isNotEmpty()
                .allSatisfy(endpoint -> {
                    assertThat(status(endpoint, customer)).isEqualTo(403);
                    assertThat(status(endpoint, admin)).isEqualTo(403);
                });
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

            assertThat(endpoints(path -> !open.contains(path)).stream().filter(endpoint -> !isPublic(endpoint)))
                    .hasSizeGreaterThan(20)
                    .allSatisfy(endpoint -> assertThat(refusal(endpoint, token)).isEqualTo("SECOND_FACTOR_REQUIRED"));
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
            List<Endpoint> work = endpoints(path ->
                    path.startsWith("/api/v1/admin/") || (role.equals("OWNER") && path.startsWith("/api/v1/owner/")));

            jdbc.update("UPDATE sessions SET second_factor_at = NULL");
            assertThat(work)
                    .isNotEmpty()
                    .allSatisfy(endpoint -> assertThat(refusal(endpoint, token)).isEqualTo("SECOND_FACTOR_REQUIRED"));

            jdbc.update("DELETE FROM authenticators");
            assertThat(work)
                    .allSatisfy(
                            endpoint -> assertThat(refusal(endpoint, token)).isEqualTo("SECOND_FACTOR_SETUP_REQUIRED"));
            jdbc.update("UPDATE sessions SET second_factor_at = now()");
            assertThat(work)
                    .as("an app that is gone")
                    .allSatisfy(
                            endpoint -> assertThat(refusal(endpoint, token)).isEqualTo("SECOND_FACTOR_SETUP_REQUIRED"));
            assertThat(api.get(token, "/api/v1/auth/sessions").status())
                    .as("no work of an admin")
                    .isEqualTo(200);
        }
    }

    @Test
    void refundsAndChangesOfRightsNeedACodeOfTheLastFiveMinutes() {
        String owner = logins.tokenOf("OWNER");
        List<Endpoint> dangerous =
                endpoints(path -> path.startsWith("/api/v1/owner/") || path.endsWith("/refund")).stream()
                        .filter(endpoint -> !endpoint.method().equals(HttpMethod.GET))
                        .toList();
        assertThat(dangerous).hasSizeGreaterThan(6);

        jdbc.update("UPDATE sessions SET second_factor_at = now() - interval '301 seconds'");
        assertThat(dangerous)
                .allSatisfy(endpoint -> assertThat(refusal(endpoint, owner)).isEqualTo("SECOND_FACTOR_REQUIRED"));
        assertThat(api.get(owner, "/api/v1/owner/admins").status()).isEqualTo(200);

        jdbc.update("UPDATE sessions SET second_factor_at = now() - interval '280 seconds'");
        assertThat(dangerous)
                .allSatisfy(endpoint -> assertThat(status(endpoint, owner)).isNotIn(401, 403));
    }

    /** By its path, because the rule must not wait for the endpoint. */
    @Test
    void cancellingAShowNeedsACodeOfTheLastFiveMinutes() {
        var cancel = new Endpoint(HttpMethod.POST, "/api/v1/admin/showtimes/" + ID + "/cancel");
        for (String role : List.of("ADMIN", "OWNER")) {
            String token = logins.tokenOf(role);

            jdbc.update("UPDATE sessions SET second_factor_at = now() - interval '301 seconds'");
            assertThat(refusal(cancel, token)).isEqualTo("SECOND_FACTOR_REQUIRED");

            jdbc.update("UPDATE sessions SET second_factor_at = now() - interval '280 seconds'");
            assertThat(status(cancel, token)).isNotIn(401, 403);
        }
    }

    private String refusal(Endpoint endpoint, String token) {
        var answer = api.send(endpoint.method(), token, endpoint.path(), null);
        assertThat(answer.status()).isEqualTo(403);
        return answer.code();
    }

    private int status(Endpoint endpoint, String token) {
        return api.send(endpoint.method(), token, endpoint.path(), null).status();
    }

    private List<Endpoint> endpoints(Predicate<String> wanted) {
        var found = new ArrayList<Endpoint>();
        mapping.getHandlerMethods().keySet().forEach(info -> {
            var methods = info.getMethodsCondition().getMethods();
            for (String pattern : info.getPatternValues()) {
                String path = pattern.replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
                if (!wanted.test(path)) {
                    continue;
                }
                if (methods.isEmpty()) {
                    found.add(new Endpoint(HttpMethod.GET, path));
                }
                methods.forEach(method -> found.add(new Endpoint(method.asHttpMethod(), path)));
            }
        });
        return found;
    }

    private static boolean isPublic(Endpoint endpoint) {
        return matches(SecurityConfig.PUBLIC_PATHS, endpoint.path())
                || (endpoint.method().equals(HttpMethod.GET)
                        && matches(SecurityConfig.PUBLIC_TO_READ, endpoint.path()));
    }

    private static boolean matches(String[] patterns, String path) {
        var matcher = new AntPathMatcher();
        return Arrays.stream(patterns).anyMatch(pattern -> matcher.match(pattern, path));
    }
}
