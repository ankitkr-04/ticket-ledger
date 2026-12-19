package com.ticketledger.util;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import com.ticketledger.exception.ApplicationException;
import com.ticketledger.security.AuthenticatedUser;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class SecurityUtil {

    public static AuthenticatedUser getAuthenticatedUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof AuthenticatedUser)) {
            // This implies a configuration error or an unauthorized request reaching a protected service
            throw new ApplicationException(
                    "No authenticated user found in SecurityContext",
                    "INTERNAL_SECURITY_ERROR",
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    Map.of()) {};
        }

        return (AuthenticatedUser) authentication.getPrincipal();
    }
}
