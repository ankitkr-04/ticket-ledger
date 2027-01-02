package com.ticketledger.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.ticketledger.support.AllRows;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/**
 * Nobody can read or change what belongs to another customer. Finds all routes outside of the work of admins that take
 * an ID, in the path or in the body. A new one fails here until somebody writes down whose ID it is.
 */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class ForeignCustomerIntegrationTest {

    /** What a cinema shows to everybody belongs to no customer. */
    private static final Set<String> OF_NO_CUSTOMER = Set.of(
            "GET /api/v1/theaters/{theaterId}",
            "GET /api/v1/movies/{movieId}",
            "GET /api/v1/showtimes/{showtimeId}",
            "GET /api/v1/showtimes/{showtimeId}/seats",
            "GET /api/v1/showtimes/{showtimeId}/seats/taken",
            "POST /api/v1/bookings");

    /** Called without a login. The ID names a code that was sent to somebody, and the field in the body. */
    private static final Map<String, String> ABOUT_A_CODE = Map.of(
            "POST /api/v1/auth/register/confirm", "registrationId",
            "POST /api/v1/auth/register/resend", "registrationId",
            "POST /api/v1/auth/password/reset", "resetId",
            "POST /api/v1/auth/google/confirm", "loginId");

    private static final String STRANGER = "stranger@example.com";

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

    /** The stranger knows the own password, so that only the foreign ID is wrong. */
    @BeforeEach
    void giveTheCustomerSomething() {
        api = new ApiCalls(client);
        String hash = passwordEncoder.encode(RouteCalls.PASSWORD);
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES (?, '', 'CUSTOMER')", STRANGER);
        jdbc.update("UPDATE users SET password_hash = ?", hash);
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
    }

    @Test
    void foreignIsTheSameAsUnknownAndNothingChanges() {
        String customer = logins.tokenOf(RouteCalls.CUSTOMER);
        String stranger = logins.tokenOf(STRANGER);
        List<String> routes = routesWithAnId().stream()
                .filter(route -> !OF_NO_CUSTOMER.contains(route) && !ABOUT_A_CODE.containsKey(route))
                .toList();
        assertThat(routes).hasSizeGreaterThanOrEqualTo(6);
        Map<String, String> before = AllRows.of(jdbc, Set.of("login_attempts"));

        assertThat(routes).allSatisfy(route -> {
            Answer foreign = call(route, stranger, ForeignCustomerIntegrationTest::idOfTheCustomer);
            Answer unknown = call(route, stranger, name -> UUID.randomUUID().toString());

            assertThat(foreign.status()).as("%s", foreign.body()).isEqualTo(404);
            assertThat(foreign.code()).isNotEqualTo("RESOURCE_NOT_FOUND");
            assertThat(withoutIds(foreign)).isEqualTo(withoutIds(unknown));
        });
        assertThat(AllRows.of(jdbc, Set.of("login_attempts"))).containsExactlyInAnyOrderEntriesOf(before);

        assertThat(routes).as("the customer finds all of them").allSatisfy(route -> {
            // Some of these routes end sessions, and their order differs each time.
            jdbc.update("UPDATE sessions SET revoked_at = NULL, end_reason = NULL");
            assertThat(call(route, customer, ForeignCustomerIntegrationTest::idOfTheCustomer)
                            .status())
                    .isNotEqualTo(404);
        });
    }

    /** A wrong code is counted, and a new code can be sent. Both are meant, and neither may change an account. */
    @Test
    void foreignCodeIsTheSameAsUnknownAndChangesNoAccount() {
        var codes = new HashMap<String, UUID>();
        codes.put(
                "registrationId",
                code("REGISTRATION", "INSERT INTO registrations (id, password_hash) VALUES (?, 'x')"));
        codes.put("resetId", code("PASSWORD_RESET", null));
        codes.put(
                "loginId",
                code(
                        "GOOGLE_LOGIN",
                        "INSERT INTO external_login_requests (id, provider, subject) VALUES (?, 'GOOGLE', 'new')"));
        Set<String> mayChange = Set.of("one_time_codes", "login_attempts", "mails", "security_events");
        Map<String, String> before = AllRows.of(jdbc, mayChange);

        assertThat(ABOUT_A_CODE).allSatisfy((route, field) -> {
            Answer foreign = withId(route, field, codes.get(field));
            Answer unknown = withId(route, field, UUID.randomUUID());

            assertThat(withoutIds(foreign)).isEqualTo(withoutIds(unknown));
        });

        assertThat(AllRows.of(jdbc, mayChange)).containsExactlyInAnyOrderEntriesOf(before);
    }

    /** Otherwise a list here could hide a route that is gone. */
    @Test
    void theListsNameOnlyRoutesThatExist() {
        assertThat(routesWithAnId()).containsAll(OF_NO_CUSTOMER).containsAll(ABOUT_A_CODE.keySet());
    }

    private record OneId(UUID ticketId) {}

    private record ListOfIds(List<UUID> tickets) {}

    private record ListOfRecords(String note, List<OneId> tickets) {}

    private record OptionalRecord(Optional<ListOfRecords> group) {}

    private record NoId(String note, List<String> seats) {}

    @Test
    void idsAreFoundWhereverTheyStandInABody() {
        assertThat(List.of(OneId.class, ListOfIds.class, ListOfRecords.class, OptionalRecord.class))
                .allMatch(ForeignCustomerIntegrationTest::namesAnId);
        assertThat(namesAnId(NoId.class)).isFalse();
    }

    private UUID code(String purpose, String belonging) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO one_time_codes (id, purpose, email, user_id) SELECT ?, ?, email,"
                        + " CASE WHEN ? <> 'REGISTRATION' THEN id END FROM users WHERE email = ?",
                id,
                purpose,
                purpose,
                RouteCalls.CUSTOMER);
        if (belonging != null) {
            jdbc.update(belonging, id);
        }
        return id;
    }

    private Answer withId(String route, String field, UUID id) {
        var body = new HashMap<String, Object>(RouteCalls.bodyFor(route));
        assertThat(body).containsKey(field);
        body.put(field, id);
        return api.post(null, route.substring("POST ".length()), body);
    }

    private Answer call(String route, String token, UnaryOperator<String> idOf) {
        var method = HttpMethod.valueOf(route.substring(0, route.indexOf(' ')));
        String path = RouteCalls.path(route.substring(route.indexOf(' ') + 1), idOf);
        return api.send(method, token, path, RouteCalls.bodyFor(route));
    }

    private static String idOfTheCustomer(String name) {
        assertThat(RouteCalls.IDS).containsKey(name);
        return RouteCalls.IDS.get(name);
    }

    private List<String> routesWithAnId() {
        return mapping.getHandlerMethods().entrySet().stream()
                .flatMap(entry -> Route.namesOf(entry.getKey()).stream()
                        .filter(route -> route.contains("{") || bodyNamesAnId(entry.getValue())))
                .filter(route -> !route.contains(" /api/v1/admin/") && !route.contains(" /api/v1/owner/"))
                .toList();
    }

    private static boolean bodyNamesAnId(HandlerMethod method) {
        return Arrays.stream(method.getMethodParameters())
                .filter(parameter -> parameter.hasParameterAnnotation(RequestBody.class))
                .anyMatch(parameter -> namesAnId(parameter.getGenericParameterType()));
    }

    /** Also inside of other records, lists and optional fields. */
    private static boolean namesAnId(Type type) {
        return switch (type) {
            case ParameterizedType full ->
                Arrays.stream(full.getActualTypeArguments()).anyMatch(ForeignCustomerIntegrationTest::namesAnId);
            case Class<?> plain
            when plain.isRecord() ->
                Arrays.stream(plain.getRecordComponents()).anyMatch(part -> namesAnId(part.getGenericType()));
            default -> type == UUID.class;
        };
    }

    private static String withoutIds(Answer answer) {
        return answer.status()
                + String.valueOf(answer.body())
                        .replaceAll("[0-9a-f]{8}-[0-9a-f-]{27}", "ID")
                        .replaceAll("[0-9a-f]{32}", "ID");
    }
}
