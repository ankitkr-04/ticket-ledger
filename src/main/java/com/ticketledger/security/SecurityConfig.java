package com.ticketledger.security;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.boot.actuate.autoconfigure.web.server.ManagementPortType;
import org.springframework.boot.actuate.endpoint.web.WebServerNamespace;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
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
        RouteConstant.WEBHOOK_PATH + "/**", // Stripe signs its calls instead
        "/livez", // For load balancers
        "/readyz",
        "/swagger-ui/**", // Swagger is only switched on in the dev profile
        "/swagger-ui.html",
        "/v3/api-docs/**",
    };

    private final JwtUserConverter jwtUserConverter;
    private final SecurityErrorHandler errorHandler;

    /** Looks at no token at all, so an expired one in the header cannot break a login or a refresh. */
    @Bean
    @Order(1)
    public SecurityFilterChain publicChain(HttpSecurity http) {
        return stateless(http.securityMatcher(PUBLIC_PATHS))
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
    public SecurityFilterChain apiChain(HttpSecurity http) {
        return withToken(stateless(http))
                .authorizeHttpRequests(requests -> requests
                        // Otherwise the error page of a public request would turn its status into 401.
                        .dispatcherTypeMatchers(DispatcherType.ERROR)
                        .permitAll()
                        // Here and not on each method, so that a forgotten annotation opens nothing.
                        .requestMatchers(RouteConstant.ADMIN_PATH + "/**")
                        .hasAnyRole("ADMIN", "OWNER")
                        .requestMatchers(RouteConstant.OWNER_PATH + "/**")
                        .hasRole("OWNER")
                        .anyRequest()
                        .authenticated())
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

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return source;
    }
}
