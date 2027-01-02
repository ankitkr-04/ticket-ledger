package com.ticketledger.service.mail;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.OneTimeCodeProperties;
import com.ticketledger.domain.entity.AdminInvitation;
import com.ticketledger.domain.enums.MailKind;
import com.ticketledger.domain.repository.AdminInvitationRepository;
import com.ticketledger.service.login.OneTimeCodes;
import com.ticketledger.util.CryptoUtil;

import lombok.RequiredArgsConstructor;

/**
 * Writes the mails that hold a code. The code is made here, a moment before the mail goes out, and only its hash is
 * saved. So each try to send a mail has another code, and the one before stops working.
 */
@Component
@RequiredArgsConstructor
public class SecretTexts {

    private final OneTimeCodes codes;
    private final OneTimeCodeProperties codeProperties;
    private final AdminInvitationRepository invitationRepository;

    /** @return empty if nobody should get the mail any more, or never should have */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> write(MailKind kind, UUID secretId) {
        return switch (kind) {
            case REGISTRATION_CODE -> codes.renew(secretId).map(this::registration);
            case PASSWORD_RESET_CODE -> codes.renew(secretId).map(this::passwordReset);
            case AUTHENTICATOR_CODE -> codes.renew(secretId).map(this::authenticator);
            case GOOGLE_LOGIN_CODE -> codes.renew(secretId).map(this::googleLogin);
            case ACCOUNT_PROOF_CODE -> codes.renew(secretId).map(this::accountProof);
            case EMAIL_CHANGE_CODE -> codes.renew(secretId).map(this::emailChange);
            case ADMIN_INVITATION -> invitation(secretId);
            default -> throw new IllegalArgumentException("A mail of the kind " + kind + " has no secret");
        };
    }

    private String registration(String code) {
        return """
                Your code: %s

                Enter it where you registered, and your account is ready. It works once and for %d minutes.
                If you got more than one code, take the one from the newest mail.

                You did not register? Then somebody typed your email. Without this code nothing happens. Never tell it
                to anybody.
                """.formatted(code, codeProperties.lifetime().toMinutes());
    }

    private String passwordReset(String code) {
        return """
                Your code: %s

                Enter it together with a new password. It works once and for %d minutes. You will be logged out on all
                devices.

                You did not ask for this? Then somebody typed your email. Without this code your password stays as it
                is. Never tell it to anybody.
                """.formatted(code, codeProperties.lifetime().toMinutes());
    }

    private String authenticator(String code) {
        return """
                Your code: %s

                Enter it to connect an authenticator app with your account. It works once and for %d minutes.
                If you got more than one code, take the one from the newest mail.

                You did not ask for this? Then somebody is logged in to your account who should not be. Use "forgot
                password" now: it logs everybody out. Never tell this code to anybody.
                """.formatted(code, codeProperties.lifetime().toMinutes());
    }

    private String googleLogin(String code) {
        return """
                Your code: %s

                Enter it where you signed in with Google. We ask only this one time, to be sure that the email is yours.
                It works once and for %d minutes.

                You did not sign in? Then somebody uses your email at Google. Without this code nothing happens. Never
                tell it to anybody.
                """.formatted(code, codeProperties.lifetime().toMinutes());
    }

    private String accountProof(String code) {
        return """
                Your code: %s

                Enter it to confirm a change of your account: another email, one login less, or the end of the account.
                It works once and for %d minutes. If you got more than one code, take the one from the newest mail.

                You did not ask for this? Then somebody is logged in to your account who should not be. Use "forgot
                password" now: it logs everybody out. Never tell this code to anybody.
                """.formatted(code, codeProperties.lifetime().toMinutes());
    }

    private String emailChange(String code) {
        return """
                Your code: %s

                Enter it in your account, and this address becomes its email. It works once and for %d minutes.
                If you got more than one code, take the one from the newest mail.

                You did not ask for this? Then somebody typed your email. Without this code nothing happens. Never tell
                it to anybody.
                """.formatted(code, codeProperties.lifetime().toMinutes());
    }

    private Optional<String> invitation(UUID invitationId) {
        return invitationRepository
                .findByIdWithLock(invitationId)
                .filter(found -> found.isOpen(Instant.now()))
                .map(this::invitation);
    }

    private String invitation(AdminInvitation invitation) {
        String code = CryptoUtil.generateOpaqueToken();
        invitation.setCodeHash(CryptoUtil.sha256(code));
        return """
                You are invited to become an admin of a theatre on TicketLedger.

                Your code: %s

                Log in to your account, or register first, and accept the invitation with this code. It works once and
                until %s (UTC). Whoever has the code can become the admin, so do not pass it on.

                You did not expect this? Then ignore this mail.
                """.formatted(code, LocalDate.ofInstant(invitation.getExpiresAt(), ZoneOffset.UTC));
    }
}
