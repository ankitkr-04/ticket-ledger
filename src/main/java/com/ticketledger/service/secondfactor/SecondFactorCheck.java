package com.ticketledger.service.secondfactor;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.ticketledger.config.properties.SecondFactorProperties;
import com.ticketledger.domain.repository.AuthenticatorRepository;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;

import lombok.RequiredArgsConstructor;

/** Whether somebody has shown a code of the app in this session, and not too long ago. */
@Component
@RequiredArgsConstructor
public class SecondFactorCheck {

    private final AuthenticatorRepository authenticators;
    private final SecondFactorProperties properties;

    /**
     * For the work of admins and owners, who must have an app.
     *
     * @return why the request is refused, or empty
     */
    public Optional<ErrorCode> refusal(AuthenticatedUser user, boolean dangerous) {
        if (!hasApp(user)) {
            return Optional.of(ErrorCode.SECOND_FACTOR_SETUP_REQUIRED);
        }
        boolean shown = dangerous ? isFresh(user) : user.getSecondFactorAt() != null;
        return shown ? Optional.empty() : Optional.of(ErrorCode.SECOND_FACTOR_REQUIRED);
    }

    /**
     * For dangerous changes of an own account. Whoever has no app is not asked.
     *
     * @return why the request is refused, or empty
     */
    public Optional<ErrorCode> refusalIfAppExists(AuthenticatedUser user) {
        return isFresh(user) || !hasApp(user) ? Optional.empty() : Optional.of(ErrorCode.SECOND_FACTOR_REQUIRED);
    }

    /** The same as {@link #refusalIfAppExists}, for requests that are dangerous only with some values. */
    public void requireFreshIfAppExists(AuthenticatedUser user) {
        refusalIfAppExists(user).ifPresent(code -> {
            throw new ApplicationException(code);
        });
    }

    private boolean hasApp(AuthenticatedUser user) {
        return authenticators.existsById(user.getId());
    }

    private boolean isFresh(AuthenticatedUser user) {
        Instant shownAt = user.getSecondFactorAt();
        return shownAt != null && shownAt.isAfter(Instant.now().minus(properties.freshFor()));
    }
}
