package com.ticketledger.service.notification;

import java.util.Collection;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.ticketledger.domain.entity.Theater;
import com.ticketledger.domain.enums.MailKind;
import com.ticketledger.service.mail.MailOutbox;

import lombok.RequiredArgsConstructor;

/** Mails about an account. Each is saved in the transaction of the change that it tells about. */
@Component
@RequiredArgsConstructor
public class AccountMails {

    private static final String IF_IT_WAS_NOT_YOU = """

            It was not you? Then use "forgot password" now. It logs everybody out who is in your account. If that does
            not work, answer this mail.
            """;

    private static final String ASK_THE_OWNER = """

            If you do not know why, answer this mail.
            """;

    private final MailOutbox outbox;

    public void writeRegistrationCode(String email, UUID registrationId) {
        outbox.addWithSecret(MailKind.REGISTRATION_CODE, email, "Confirm your email", registrationId);
    }

    public void writeAccountExists(String email) {
        outbox.add(MailKind.ACCOUNT_EXISTS, email, "You already have an account", """
                Somebody tried to register with your email, but it already has an account. Nothing has changed.

                Was it you? Then log in. If you do not know your password, or never confirmed your email, use "forgot
                password". If it was not you, there is nothing to do.
                """);
    }

    public void writePasswordResetCode(String email, UUID resetId) {
        outbox.addWithSecret(MailKind.PASSWORD_RESET_CODE, email, "Choose a new password", resetId);
    }

    public void writeInvitation(String email, UUID invitationId) {
        outbox.addWithSecret(MailKind.ADMIN_INVITATION, email, "You are invited to be an admin", invitationId);
    }

    public void writePasswordChanged(String email) {
        outbox.add(MailKind.PASSWORD_CHANGED, email, "Your password was changed", """
                The password of your account was changed. All other devices were logged out.
                """ + IF_IT_WAS_NOT_YOU);
    }

    public void writePasswordReset(String email) {
        outbox.add(MailKind.PASSWORD_RESET, email, "You have a new password", """
                The password of your account was replaced with a code from a mail to this address. All devices were
                logged out.
                """ + IF_IT_WAS_NOT_YOU);
    }

    public void writeTokenReused(String email) {
        outbox.add(MailKind.TOKEN_REUSED, email, "We logged a device out", """
                The login of one of your devices was used in two places, so somebody may have a copy of it. We ended it.
                This can also happen by mistake, when an app loses its connection. Then just log in again.
                """ + IF_IT_WAS_NOT_YOU);
    }

    public void writeRightsGiven(String email, Collection<Theater> theaters) {
        String names = theaters.stream().map(Theater::getName).sorted().collect(Collectors.joining(", "));
        outbox.add(
                MailKind.ADMIN_RIGHTS_GIVEN, email, "You are an admin now", """
                Your account may now act as an admin in: %s
                """.formatted(names) + IF_IT_WAS_NOT_YOU);
    }

    public void writeRightsTaken(String email, Theater theater) {
        outbox.add(
                MailKind.ADMIN_RIGHTS_TAKEN,
                email,
                "Your rights were changed",
                """
                Your account may no longer act as an admin in: %s
                """.formatted(theater.getName()) + ASK_THE_OWNER);
    }

    public void writeNoLongerAdmin(String email) {
        outbox.add(MailKind.ADMIN_RIGHTS_TAKEN, email, "Your rights were changed", """
                Your account is no longer an admin account and was logged out. Your bookings stay.
                """ + ASK_THE_OWNER);
    }
}
