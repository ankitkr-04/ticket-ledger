package com.ticketledger.security;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;

import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.entity.UserSession;
import com.ticketledger.service.login.SessionService;

import lombok.RequiredArgsConstructor;

/**
 * Loads the session and the user behind a valid token. They are read from the database and not from the token, so a
 * logout, a disabled or deleted user and a changed role take effect at once.
 */
@Component
@RequiredArgsConstructor
public class JwtUserConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    private final SessionService sessionService;

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        UserSession session = sessionService
                .findOpen(id(jwt.getClaimAsString(JwtService.SESSION_CLAIM)), id(jwt.getSubject()))
                .orElseThrow(JwtUserConverter::sessionIsOver);
        User user = session.getUser();
        return UsernamePasswordAuthenticationToken.authenticated(
                new AuthenticatedUser(user.getId(), session.getId(), session.getSecondFactorAt(), session.isHalfOpen()),
                jwt,
                // Without a role nothing opens, also no endpoint that is added later.
                session.isHalfOpen()
                        ? List.of()
                        : List.of(new SimpleGrantedAuthority(
                                "ROLE_" + user.getRole().name())));
    }

    /** Any other exception than one of Spring Security would become a 500. */
    private static UUID id(@Nullable String claim) {
        if (claim == null) {
            throw sessionIsOver();
        }
        try {
            return UUID.fromString(claim);
        } catch (IllegalArgumentException e) {
            throw sessionIsOver();
        }
    }

    private static InvalidBearerTokenException sessionIsOver() {
        return new InvalidBearerTokenException("The session has ended");
    }
}
