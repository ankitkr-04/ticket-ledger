package com.ticketledger.security;

import java.util.List;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.boot.actuate.autoconfigure.web.server.ManagementPortType;
import org.springframework.boot.actuate.endpoint.web.WebServerNamespace;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.CsrfConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.util.Assert;
import org.springframework.web.context.support.WebApplicationContextUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import com.ticketledger.config.CorsProperties;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.filter.RequestIdFilter;
import com.ticketledger.service.secondfactor.SecondFactorCheck;

import lombok.RequiredArgsConstructor;

/**
 * The first chain whose paths match handles the request. The last one matches everything, so a path that
 * nobody thought of needs a token instead of being open.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    static final String[] PUBLIC_PATHS = {
        RouteConstant.AUTH_PATH + "/login",
        RouteConstant.AUTH_PATH + "/register",
        RouteConstant.AUTH_PATH + "/register/confirm",
        RouteConstant.AUTH_PATH + "/register/resend",
        RouteConstant.AUTH_PATH + "/password/forgot",
        RouteConstant.AUTH_PATH + "/password/reset",
        RouteConstant.AUTH_PATH + "/refresh",
        RouteConstant.GOOGLE_PATH,
        RouteConstant.GOOGLE_PATH + "/nonce",
        RouteConstant.GOOGLE_PATH + "/confirm",
        RouteConstant.WEBHOOK_PATH + "/**", // Stripe signs its calls instead
        "/livez", // For load balancers
        "/readyz",
        "/swagger-ui/**", // Swagger is only switched on in the dev profile
        "/swagger-ui.html",
        "/v3/api-docs/**",
    };

    /** Only GET and HEAD, its form without a body. Each path is written out, so that a new one below them is not open by accident. */
    static final String[] PUBLIC_TO_READ = {
        RouteConstant.CITY_PATH,
        RouteConstant.THEATER_PATH,
        RouteConstant.THEATER_PATH + "/{id}",
        RouteConstant.MOVIE_PATH,
        RouteConstant.MOVIE_PATH + "/{id}",
        RouteConstant.SHOWTIME_PATH,
        RouteConstant.SHOWTIME_PATH + "/{id}",
        RouteConstant.SHOWTIME_PATH + "/{id}/seats",
        RouteConstant.SHOWTIME_PATH + "/{id}/seats/taken",
    };

    private static final String[] DANGEROUS_FOR_THE_ACCOUNT = {
        RouteConstant.AUTH_PATH + "/password",
        RouteConstant.AUTH_PATH + "/authenticator",
        RouteConstant.AUTH_PATH + "/recovery-codes",
        RouteConstant.INVITATION_PATH + "/accept",
    };

    private final JwtUserConverter jwtUserConverter;
    private final SecurityErrorHandler errorHandler;

    /** Looks at no token at all, so an expired one in the header cannot break a login or a refresh. */
    @Bean
    @Order(1)
    public SecurityFilterChain publicChain(HttpSecurity http) {
        return stateless(http.securityMatchers(requests -> requests.requestMatchers(PUBLIC_PATHS)
                        .requestMatchers(HttpMethod.GET, PUBLIC_TO_READ)
                        .requestMatchers(HttpMethod.HEAD, PUBLIC_TO_READ)))
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .build();
    }

    /**
     * Metrics are open, because a monitoring program cannot log in. The network protects their port instead. Matches
     * every path there: nothing but the endpoints for monitoring exists on that port.
     */
    @Bean
    @Order(2)
    public SecurityFilterChain managementChain(HttpSecurity http, Environment environment) {
        Assert.state(
                ManagementPortType.get(environment) == ManagementPortType.DIFFERENT,
                "MANAGEMENT_PORT must differ from the port of the API, or everybody could read the metrics");
        return stateless(http.securityMatcher(SecurityConfig::isOnManagementPort))
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .build();
    }

    @Bean
    @Order(3)
    public SecurityFilterChain apiChain(HttpSecurity http, SecondFactorCheck secondFactorCheck) {
        var secondFactor = new SecondFactorRules(secondFactorCheck);
        return withToken(stateless(http))
                .authorizeHttpRequests(requests -> requests
                        // Otherwise the error page of a public request would turn its status into 401.
                        .dispatcherTypeMatchers(DispatcherType.ERROR)
                        .permitAll()
                        // Here and not on each method, so that a forgotten annotation opens nothing.
                        .requestMatchers(
                                HttpMethod.POST,
                                RouteConstant.ADMIN_BOOKING_PATH + "/*/refund",
                                RouteConstant.ADMIN_SHOWTIME_PATH + "/*/cancel")
                        .access(secondFactor.shownNow("ADMIN", "OWNER"))
                        .requestMatchers(RouteConstant.ADMIN_PATH + "/**")
                        .access(secondFactor.shown("ADMIN", "OWNER"))
                        .requestMatchers(HttpMethod.GET, RouteConstant.OWNER_PATH + "/**")
                        .access(secondFactor.shown("OWNER"))
                        // Whatever changes something here is about rights.
                        .requestMatchers(RouteConstant.OWNER_PATH + "/**")
                        .access(secondFactor.shownNow("OWNER"))
                        .requestMatchers(HttpMethod.POST, DANGEROUS_FOR_THE_ACCOUNT)
                        .access(secondFactor.shownNowByWhoeverHasAnApp())
                        .requestMatchers(HttpMethod.DELETE, RouteConstant.AUTH_PATH + "/authenticator")
                        .access(secondFactor.shownNowByWhoeverHasAnApp())
                        // The only two for a login that still needs the code of the app.
                        .requestMatchers(
                                HttpMethod.POST,
                                RouteConstant.AUTH_PATH + "/second-factor",
                                RouteConstant.AUTH_PATH + "/logout")
                        .authenticated()
                        .anyRequest()
                        .hasAnyRole(SecondFactorRules.EVERY_ROLE))
                .build();
    }

    private static boolean isOnManagementPort(HttpServletRequest request) {
        return WebServerApplicationContext.hasServerNamespace(
                WebApplicationContextUtils.getWebApplicationContext(request.getServletContext()),
                WebServerNamespace.MANAGEMENT.getValue());
    }

    private static HttpSecurity stateless(HttpSecurity http) {
        // CSRF abuses cookies that a browser sends by itself. We only accept a token in a header.
        return http.csrf(CsrfConfigurer::disable)
                .cors(cors -> {})
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
    }

    private HttpSecurity withToken(HttpSecurity http) {
        return http.oauth2ResourceServer(server -> server.jwt(jwt -> jwt.jwtAuthenticationConverter(jwtUserConverter))
                        .authenticationEntryPoint(errorHandler)
                        .accessDeniedHandler(errorHandler))
                .exceptionHandling(
                        errors -> errors.authenticationEntryPoint(errorHandler).accessDeniedHandler(errorHandler));
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration configuration) {
        return configuration.getAuthenticationManager();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(CorsProperties properties) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(properties.allowedOrigins());
        cors.setAllowedMethods(properties.allowedMethods());
        cors.setAllowedHeaders(properties.allowedHeaders());
        cors.setAllowCredentials(properties.allowCredentials());
        // Browsers hide these from the script of an app on another origin otherwise.
        cors.setExposedHeaders(List.of(
                HttpHeaders.ETAG, HttpHeaders.LOCATION, HttpHeaders.RETRY_AFTER, RequestIdFilter.REQUEST_ID_HEADER));

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return source;
    }
}
