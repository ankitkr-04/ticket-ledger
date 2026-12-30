package com.ticketledger.security;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.secondfactor.SecondFactorCheck;

import lombok.RequiredArgsConstructor;

/**
 * Rules for paths that need a code of the authenticator app besides a role. The role is checked first, so somebody
 * without it does not hear about an app. Spring's own {@code RequiredFactor} knows the age of a proof, but not
 * whether the person has an app at all, and that decides here between three answers.
 */
@RequiredArgsConstructor
class SecondFactorRules {

    /** A login that still needs the code of the app has none of them. */
    static final String[] EVERY_ROLE = {"CUSTOMER", "ADMIN", "OWNER"};

    private final SecondFactorCheck check;

    /** At some time in this session. */
    AuthorizationManager<RequestAuthorizationContext> shown(String... roles) {
        return withRole(roles, user -> check.refusal(user, false));
    }

    /** A few minutes ago at most. */
    AuthorizationManager<RequestAuthorizationContext> shownNow(String... roles) {
        return withRole(roles, user -> check.refusal(user, true));
    }

    AuthorizationManager<RequestAuthorizationContext> shownNowByWhoeverHasAnApp() {
        return withRole(EVERY_ROLE, check::refusalIfAppExists);
    }

    private static AuthorizationManager<RequestAuthorizationContext> withRole(
            String[] roles, Function<AuthenticatedUser, Optional<ErrorCode>> refusal) {
        return AuthorizationManagers.allOf(
                AuthorityAuthorizationManager.hasAnyRole(roles), (authentication, request) -> {
                    var user = (AuthenticatedUser) Objects.requireNonNull(
                            Objects.requireNonNull(authentication.get()).getPrincipal());
                    ErrorCode code = refusal.apply(user).orElse(null);
                    return code == null ? new AuthorizationDecision(true) : new MissingSecondFactor(code);
                });
    }
}
