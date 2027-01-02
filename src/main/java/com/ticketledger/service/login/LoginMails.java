package com.ticketledger.service.login;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.SecurityEventKind;
import com.ticketledger.domain.enums.UserRole;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.domain.repository.UserSessionRepository;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.notification.AccountMails;
import com.ticketledger.service.rights.SecurityEvents;
import com.ticketledger.service.secondfactor.SecondFactorCheck;

import lombok.RequiredArgsConstructor;

/** Tells people about logins to their account, and lets them switch that off as far as it is safe. */
@Service
@RequiredArgsConstructor
public class LoginMails {

    private static final Map<String, Object> COST =
            Map.of("warning", "If somebody steals your login, you will not hear about it.");

    private final UserRepository userRepository;
    private final UserSessionRepository sessionRepository;
    private final AccountMails accountMails;
    private final SecurityEvents securityEvents;
    private final SecondFactorCheck secondFactorCheck;

    /** Call it while the user is locked and before the new session is saved, which would make its device a known one. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void tellAboutLogin(User user, @Nullable String device, Instant now) {
        if (areOn(user) && (user.getRole() != UserRole.CUSTOMER || isNewDevice(user.getId(), device))) {
            accountMails.writeNewLogin(user, device, now);
        }
    }

    @Transactional(readOnly = true)
    public boolean areOn(UUID userId) {
        return areOn(find(userId));
    }

    /** @param understood whether the user has seen what it costs; only an admin has to */
    @Transactional
    public void change(AuthenticatedUser currentUser, boolean on, boolean understood) {
        UUID userId = currentUser.getId();
        userRepository.lockAlsoIfDeleted(userId);
        User user = find(userId);
        if (user.getRole() == UserRole.OWNER && !on) {
            throw new ApplicationException(ErrorCode.CANNOT_BE_SWITCHED_OFF);
        }
        if (user.isLoginMails() == on) {
            return;
        }
        if (!on) {
            secondFactorCheck.requireFreshIfAppExists(currentUser);
            if (user.getRole() == UserRole.ADMIN && !understood) {
                throw new ApplicationException(ErrorCode.WARNING_NOT_CONFIRMED, COST);
            }
            // A thief would do this first.
            accountMails.writeLoginMailsOff(user);
            securityEvents.record(SecurityEventKind.LOGIN_MAILS_OFF, userId, userId, null, null);
        }
        user.setLoginMails(on);
    }

    private boolean isNewDevice(UUID userId, @Nullable String device) {
        return sessionRepository.existsAnyOfUser(userId) && !sessionRepository.existsWithDevice(userId, device);
    }

    /** The owner can do the most harm, so a stored "off" does not count. */
    private static boolean areOn(User user) {
        return user.getRole() == UserRole.OWNER || user.isLoginMails();
    }

    private User find(UUID userId) {
        return userRepository
                .findById(userId)
                .filter(User::mayLogIn)
                .orElseThrow(() -> new ApplicationException(ErrorCode.USER_NOT_FOUND));
    }
}
