package com.ticketledger.security;

import java.util.List;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.ticketledger.domain.enums.TheaterAction;

/**
 * One line of {@link RouteTable}.
 *
 * @param variant if the body decides which action it is, otherwise null
 * @param yes what the least of these people gets for the call in {@link RouteCalls}: a status, or the code of an error
 *     that only the work behind the route can give
 */
record Route(
        HttpMethod method,
        String path,
        @Nullable String variant,
        Who who,
        @Nullable TheaterAction action,
        AppCode code,
        String yes) {

    enum Who {
        EVERYBODY,
        LOGGED_IN,
        /** In no cinema, or in all of their own. */
        ADMIN,
        /** Whoever has the action in this cinema. Nobody has it by their role, not even the owner. */
        ADMIN_OF_THE_CINEMA,
        OWNER
    }

    /** Whether a code of the authenticator app is needed. */
    enum AppCode {
        NO,
        /** At any time in this session. Counts for everything that admins and the owner do. */
        ONCE,
        /** Within the last five minutes. */
        FRESH,
        /** The same, but only for people who have an app. */
        FRESH_WITH_AN_APP,
        /** The same, and everybody else proves in another way that it is their account. */
        FRESH_AS_PROOF
    }

    Route asking(AppCode other) {
        return new Route(method, path, variant, who, action, other, yes);
    }

    Route when(String otherVariant) {
        return new Route(method, path, otherVariant, who, action, code, yes);
    }

    /** As people say it, and as {@link RouteCalls} finds it. */
    String name() {
        return method + " " + path;
    }

    String call() {
        return variant == null ? name() : name() + " " + variant;
    }

    @Override
    public String toString() {
        return call();
    }

    /** What the application really has, for example "GET /api/v1/cities". */
    static List<String> namesIn(RequestMappingHandlerMapping mapping) {
        return mapping.getHandlerMethods().keySet().stream()
                .flatMap(info -> namesOf(info).stream())
                .distinct()
                .toList();
    }

    static List<String> namesOf(RequestMappingInfo info) {
        var methods = info.getMethodsCondition().getMethods();
        return info.getPatternValues().stream()
                .flatMap(path -> methods.isEmpty()
                        ? Stream.of("ANY " + path)
                        : methods.stream().map(method -> method + " " + path))
                .toList();
    }
}
