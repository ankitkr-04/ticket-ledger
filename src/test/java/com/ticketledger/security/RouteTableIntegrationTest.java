package com.ticketledger.security;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.ticketledger.security.Route.AppCode;
import com.ticketledger.security.Route.Who;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** The application does for each route what {@link RouteTable} says, and has no other routes. */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class RouteTableIntegrationTest {

    /** Answers with another status than 401 or 403 that a call gets before the work behind the route. */
    private static final List<String> REFUSALS =
            List.of("RESOURCE_NOT_FOUND", "METHOD_NOT_ALLOWED", "INVALID_REQUEST", "MALFORMED_REQUEST");

    /** The apps of {@link Logins} have no secret, so comparing a code with theirs fails. That is behind the door. */
    private static final Set<String> COMPARES_A_CODE_OF_THE_APP = Set.of("POST /api/v1/auth/second-factor");

    private static final String ADMIN_OF_A = "admina@example.com";
    private static final String ADMIN_OF_B = "adminb@example.com";
    private static final String OWNER = "owner@example.com";

    /** Made once, because it takes long on purpose. */
    private static String passwordHash;

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    @Qualifier("requestMappingHandlerMapping") private RequestMappingHandlerMapping mapping;

    private ApiCalls api;

    @BeforeEach
    void giveEverybodySomething() {
        api = new ApiCalls(client);
        if (passwordHash == null) {
            passwordHash = passwordEncoder.encode(RouteCalls.PASSWORD);
        }
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES (?, 'unused', 'OWNER')", OWNER);
        jdbc.update("UPDATE users SET password_hash = ?", passwordHash);
        jdbc.update(
                "INSERT INTO sessions (id, user_id, expires_at) SELECT ?::uuid, id, now() + interval '1 day' FROM users"
                        + " WHERE email = ?",
                RouteCalls.IDS.get("sessionId"),
                RouteCalls.CUSTOMER);
        jdbc.update(
                "INSERT INTO external_logins (id, provider, subject, user_id) SELECT ?::uuid, 'GOOGLE', 'sub', id"
                        + " FROM users WHERE email = ?",
                RouteCalls.IDS.get("loginId"),
                RouteCalls.CUSTOMER);
        jdbc.update(
                "INSERT INTO admin_invitations (id, code_hash, created_by, expires_at)"
                        + " SELECT ?::uuid, 'hash', id, now() + interval '1 day' FROM users WHERE email = ?",
                RouteCalls.IDS.get("invitationId"),
                OWNER);
        jdbc.update(
                "INSERT INTO showtimes (id, movie_id, screen_id, start_time, end_time, free_at, language, format, status)"
                        + " SELECT ?::uuid, movie_id, screen_id, start_time + interval '3 days',"
                        + " end_time + interval '3 days', free_at + interval '3 days', language, format, 'PAUSED'"
                        + " FROM showtimes WHERE id = ?::uuid",
                RouteCalls.PAUSED_SHOW,
                RouteCalls.IDS.get("showtimeId"));
    }

    @Test
    void theApplicationHasExactlyTheRoutesOfTheTable() {
        List<String> expected = new ArrayList<>(
                RouteTable.ROUTES.stream().map(Route::name).distinct().toList());
        expected.add("ANY /error"); // Of Spring Boot, for errors outside of our own code

        assertThat(Route.namesIn(mapping)).containsExactlyInAnyOrderElementsOf(expected);
    }

    /** About the table itself: a new line must not forget it, because the program asks for it everywhere there. */
    @Test
    void everyChangeByTheOwnerNeedsAFreshCode() {
        assertThat(RouteTable.ROUTES)
                .filteredOn(route -> route.who() == Who.OWNER && !route.method().equals(HttpMethod.GET))
                .hasSizeGreaterThan(6)
                .allSatisfy(route -> assertThat(route.code()).isEqualTo(AppCode.FRESH));
    }

    static Stream<Route> routes() {
        return RouteTable.ROUTES.stream();
    }

    @ParameterizedTest
    @MethodSource("routes")
    void isOpenForThesePeopleAndForNobodyElse(Route route) {
        String customer = logins.tokenOf(RouteCalls.CUSTOMER);
        String admin = logins.tokenOf(ADMIN_OF_B);
        String owner = logins.tokenOf(OWNER);

        List<String> mayCall = new ArrayList<>();
        switch (route.who()) {
            case EVERYBODY -> mayCall.add(null);
            case LOGGED_IN -> {
                refuses(route, null, "UNAUTHORIZED");
                mayCall.addAll(List.of(customer, admin, owner));
            }
            case ADMIN, ADMIN_OF_THE_CINEMA -> {
                refuses(route, null, "UNAUTHORIZED");
                refuses(route, customer, "ACCESS_DENIED");
                mayCall.addAll(List.of(admin, owner));
            }
            case OWNER -> {
                refuses(route, null, "UNAUTHORIZED");
                refuses(route, customer, "ACCESS_DENIED");
                refuses(route, admin, "ACCESS_DENIED");
                mayCall.add(owner);
            }
        }

        // Who has an app counts there, not the role. The owner gets another refusal first in some places.
        List<String> withAnApp = route.who() == Who.LOGGED_IN ? List.of(admin) : mayCall;
        if (route.code() == AppCode.ONCE) {
            jdbc.update("UPDATE sessions SET second_factor_at = NULL");
            withAnApp.forEach(token -> refuses(route, token, "SECOND_FACTOR_REQUIRED"));
        } else if (route.code() != AppCode.NO) {
            showCodeSecondsAgo(301);
            String refusal = route.code() == AppCode.FRESH_AS_PROOF ? "PROOF_REQUIRED" : "SECOND_FACTOR_REQUIRED";
            withAnApp.forEach(token -> refuses(route, token, refusal));
        }

        switch (route.code()) {
            case NO -> jdbc.update("UPDATE sessions SET second_factor_at = NULL");
            case ONCE -> showCodeSecondsAgo(301);
            case FRESH, FRESH_WITH_AN_APP, FRESH_AS_PROOF -> showCodeSecondsAgo(280);
        }
        Answer yes = call(route, mayCall.getFirst());
        assertThat(resultOf(yes)).as("%s", yes.body()).isEqualTo(route.yes());
        mayCall.stream().skip(1).forEach(token -> {
            Answer answer = call(route, token);
            if (!route.yes().equals(resultOf(answer))) {
                assertThat(answer.status()).as("%s", answer.body()).isNotIn(401, 403);
                assertThat(answer.code()).as("%s", answer.body()).isNotIn(REFUSALS);
                if (!COMPARES_A_CODE_OF_THE_APP.contains(route.name())) {
                    assertThat(answer.status()).as("%s", answer.body()).isLessThan(500);
                }
            }
        });
    }

    /** The cinema is foreign for both. A refused try is the only place where the action can be seen today. */
    @Test
    void asksForTheActionOfTheTable() {
        List<String> foreigners = List.of(logins.tokenOf(ADMIN_OF_A), logins.tokenOf(OWNER));
        List<Route> routes = RouteTable.ROUTES.stream()
                .filter(route -> route.who() == Who.ADMIN_OF_THE_CINEMA)
                .toList();

        assertThat(routes).allSatisfy(route -> {
            for (String foreigner : foreigners) {
                jdbc.update("DELETE FROM security_events");
                assertThat(call(route, foreigner).status()).isEqualTo(404);
                assertThat(jdbc.queryForList("SELECT kind || ' ' || detail FROM security_events", String.class))
                        .containsExactly("ACCESS_REFUSED " + requireNonNull(route.action()));
            }
        });
    }

    /** The status, or the code of an error. */
    private static String resultOf(Answer answer) {
        return answer.status() < 400 ? String.valueOf(answer.status()) : answer.code();
    }

    private void refuses(Route route, String token, String code) {
        Answer answer = call(route, token);
        assertThat(answer.code()).as("%s", answer.body()).isEqualTo(code);
        assertThat(answer.status()).isEqualTo(code.equals("UNAUTHORIZED") ? 401 : 403);
    }

    private Answer call(Route route, String token) {
        return api.send(route.method(), token, RouteCalls.pathOf(route), RouteCalls.bodyFor(route.call()));
    }

    private void showCodeSecondsAgo(int seconds) {
        jdbc.update(
                "UPDATE sessions SET second_factor_at = now() - make_interval(secs => ?)"
                        + " WHERE user_id IN (SELECT id FROM authenticators)",
                seconds);
    }
}
