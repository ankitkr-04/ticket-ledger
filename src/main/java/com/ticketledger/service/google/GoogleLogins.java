package com.ticketledger.service.google;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.config.properties.GoogleProperties;
import com.ticketledger.domain.entity.ExternalLogin;
import com.ticketledger.domain.entity.ExternalLoginRequest;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.CodePurpose;
import com.ticketledger.domain.enums.LoginProvider;
import com.ticketledger.domain.enums.SecurityEventKind;
import com.ticketledger.domain.enums.SessionEndReason;
import com.ticketledger.domain.repository.ExternalLoginRepository;
import com.ticketledger.domain.repository.ExternalLoginRequestRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.login.AuthResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.context.Client;
import com.ticketledger.service.google.GoogleLoginResult.CodeSent;
import com.ticketledger.service.google.GoogleLoginResult.LoggedIn;
import com.ticketledger.service.login.LoginLimits;
import com.ticketledger.service.login.OneTimeCodes;
import com.ticketledger.service.login.SessionService;
import com.ticketledger.service.mail.MailBudget;
import com.ticketledger.service.notification.AccountMails;
import com.ticketledger.service.rights.SecurityEvents;

import lombok.RequiredArgsConstructor;

/**
 * Lets people in with their account at Google. The ID at Google decides who somebody is. The email counts only once, at
 * the first login, and only if somebody vouches for it: Google itself, or a code from the mailbox.
 */
@Service
@RequiredArgsConstructor
public class GoogleLogins {

    private final GoogleProperties properties;
    private final GoogleTokens tokens;
    private final GoogleNonces nonces;
    private final ExternalLoginRepository logins;
    private final ExternalLoginRequestRepository requests;
    private final UserRepository userRepository;
    private final OneTimeCodes codes;
    private final SessionService sessionService;
    private final LoginLimits loginLimits;
    private final MailBudget mailBudget;
    private final AccountMails accountMails;
    private final SecurityEvents securityEvents;
    private final TransactionTemplate transactionTemplate;

    /** @return a random value that has to be in the token */
    public String begin(Client client) {
        requireAvailable();
        loginLimits.countNonceRequest(client.address(), properties.nonceRequests());
        return nonces.create();
    }

    public GoogleLoginResult login(String idToken, Client client) {
        requireAvailable();
        GoogleIdentity person = loginLimits.guardGoogleToken(
                client.address(), () -> tokens.read(idToken).filter(found -> nonces.use(found.nonce())));
        String subject = person.subject();
        if (!person.vouched() && find(subject) == null) {
            return new CodeSent(sendCode(person, client));
        }
        return new LoggedIn(againIfSomebodyWasFaster(() -> transactionTemplate.execute(
                status -> enter(subject, person.vouched() ? person.email() : null, client))));
    }

    private UUID sendCode(GoogleIdentity person, Client client) {
        loginLimits.countCodeRequest(person.email(), client.address());

        return transactionTemplate.execute(status -> {
            mailBudget.requireRoomFor(CodePurpose.GOOGLE_LOGIN, client.address());
            if (userRepository
                    .findByEmail(person.email())
                    .filter(User::isDisabled)
                    .isPresent()) {
                throw refused();
            }
            UUID id = codes.open(CodePurpose.GOOGLE_LOGIN, person.email(), null);
            var request = new ExternalLoginRequest();
            request.setId(id);
            request.setProvider(LoginProvider.GOOGLE);
            request.setSubject(person.subject());
            requests.save(request);
            accountMails.writeGoogleLoginCode(person.email(), id);
            return id;
        });
    }

    public AuthResponse confirm(UUID loginId, String code, Client client) {
        requireAvailable();
        return loginLimits.guardCode(
                client.address(),
                () -> againIfSomebodyWasFaster(() -> transactionTemplate.execute(status -> codes.use(
                                loginId, CodePurpose.GOOGLE_LOGIN, code)
                        .map(used -> enter(
                                requests.findById(loginId).orElseThrow().getSubject(), used.getEmail(), client)))));
    }

    /** @param provenEmail null if nobody vouches for it. Then only an account that is joined already opens. */
    private AuthResponse enter(String subject, @Nullable String provenEmail, Client client) {
        UUID userId = find(subject);
        if (userId != null) {
            userRepository.lockAlsoIfDeleted(userId);
            // Again after the lock: a reset of the password may have removed this login since then.
            if (!userId.equals(find(subject))) {
                throw refused();
            }
        } else {
            if (provenEmail == null) {
                throw refused();
            }
            userId = userRepository
                    .findIdByEmail(provenEmail)
                    .map(found -> join(found, provenEmail))
                    .orElseGet(() -> createUser(provenEmail));
            var login = new ExternalLogin();
            login.setProvider(LoginProvider.GOOGLE);
            login.setSubject(subject);
            login.setUserId(userId);
            logins.saveAndFlush(login);
        }
        return sessionService.openWithoutPassword(userId, client.device()).orElseThrow(GoogleLogins::refused);
    }

    /**
     * Whoever reads the mailbox could also choose a new password, so nothing more is asked. But as long as nobody had
     * proved the email, a stranger could have set the password.
     */
    private UUID join(UUID userId, String provenEmail) {
        userRepository.lockAlsoIfDeleted(userId);
        User user = userRepository
                .findById(userId)
                // The email can have moved away from this account before the lock.
                .filter(found -> !found.isDisabled() && provenEmail.equalsIgnoreCase(found.getEmail()))
                .orElseThrow(GoogleLogins::refused);
        boolean confirmed = user.getEmailVerifiedAt() != null;
        if (!confirmed) {
            user.replacePassword(null);
            user.setEmailVerifiedAt(Instant.now());
            sessionService.endAllOfLockedUser(userId, SessionEndReason.PASSWORD_REMOVED);
        }
        securityEvents.record(SecurityEventKind.EXTERNAL_LOGIN_ADDED, null, userId, null, LoginProvider.GOOGLE.name());
        accountMails.writeGoogleLoginAdded(user, !confirmed);
        return userId;
    }

    private UUID createUser(String email) {
        var user = new User();
        user.setEmail(email);
        user.setEmailVerifiedAt(Instant.now());
        return userRepository.saveAndFlush(user).getId();
    }

    private @Nullable UUID find(String subject) {
        return logins.findByProviderAndSubject(LoginProvider.GOOGLE, subject)
                .map(ExternalLogin::getUserId)
                .orElse(null);
    }

    /** Two first logins of one person, or a registration at the same moment: the second one finds the account. */
    private static <T> T againIfSomebodyWasFaster(Supplier<T> attempt) {
        try {
            return attempt.get();
        } catch (DataIntegrityViolationException e) {
            return attempt.get();
        }
    }

    private void requireAvailable() {
        if (properties.clientId().isBlank()) {
            throw new ApplicationException(ErrorCode.GOOGLE_LOGIN_NOT_AVAILABLE);
        }
    }

    public int deleteOldNonces() {
        return nonces.deleteOld();
    }

    /** One text for every reason. The log knows more. */
    private static ApplicationException refused() {
        return new ApplicationException(ErrorCode.GOOGLE_LOGIN_FAILED);
    }
}
