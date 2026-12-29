package com.ticketledger.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
        List<Endpoint> closed = endpoints(path -> !isPublic(path));

        assertThat(closed)
                .hasSizeGreaterThan(5)
                .allSatisfy(endpoint -> assertThat(status(endpoint, null)).isEqualTo(401));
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

    private static boolean isPublic(String path) {
        var matcher = new AntPathMatcher();
        return Arrays.stream(SecurityConfig.PUBLIC_PATHS).anyMatch(pattern -> matcher.match(pattern, path));
    }
}
