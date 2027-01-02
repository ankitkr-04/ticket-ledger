package com.ticketledger.service.notification;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.ticketledger.domain.entity.Theater;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.MailKind;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.service.mail.MailOutbox;
import com.ticketledger.util.Texts;

import lombok.RequiredArgsConstructor;

/** Mails about an account. Each is saved in the transaction of the change that it tells about. */
@Component
@RequiredArgsConstructor
public class AccountMails {

    private static final int LONGEST_DEVICE = 100;

    /** Such as 192.0.2.1/pay. Group 1 is there if it is only a version, such as Chrome/149.0.0.0. */
    private static final Pattern NUMBER_ADDRESS =
            Pattern.compile("(\\p{L}/\\d{1,3}+(?:\\.\\d{1,3}+){3,}+(?=[ );,]|$))|\\d{1,3}+(?:\\.\\d{1,3}+){3,}+");

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern(
                    "d MMMM uuuu, HH:mm 'UTC'", Locale.ENGLISH)
            .withZone(ZoneOffset.UTC);

    private static final String IF_IT_WAS_NOT_YOU = """

            It was not you? Then use "forgot password" now. It logs everybody out who is in your account. If that does
            not work, answer this mail.
            """;

    private static final String ASK_THE_OWNER = """

            If you do not know why, answer this mail.
            """;

    private final MailOutbox outbox;
    private final AccountMailLimits limits;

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

    public void writePasswordChanged(User user) {
        addWithinLimit(MailKind.PASSWORD_CHANGED, user, "Your password was changed", """
                The password of your account was changed. All other devices were logged out.
                """ + IF_IT_WAS_NOT_YOU);
    }

    /** @param googleRemoved whether the account could be opened with Google before */
    public void writePasswordReset(User user, boolean googleRemoved) {
        String google = googleRemoved
                ? "\nThe login with Google was removed too. You can connect it again: just log in with Google.\n"
                : "";
        addWithinLimit(MailKind.PASSWORD_RESET, user, "You have a new password", """
                The password of your account was replaced with a code from a mail to this address. All devices were
                logged out.
                """ + google + IF_IT_WAS_NOT_YOU);
    }

    public void writeTokenReused(User user) {
        addWithinLimit(MailKind.TOKEN_REUSED, user, "We logged a device out", """
                The login of one of your devices was used in two places, so somebody may have a copy of it. We ended it.
                This can also happen by mistake, when an app loses its connection. Then just log in again.
                """ + IF_IT_WAS_NOT_YOU);
    }

    /** @param device what the client says about itself: anybody can write anything there */
    public void writeNewLogin(User user, @Nullable String device, Instant time) {
        String name = device == null ? "" : harmless(device);
        addWithinLimit(
                MailKind.NEW_LOGIN,
                user,
                "New login to your account",
                """
                Somebody logged in to your account.

                Time: %s
                The device calls itself: %s
                """.formatted(TIME.format(time), name.isEmpty() ? "(nothing)" : '"' + name + '"') + IF_IT_WAS_NOT_YOU);
    }

    public void writeLoginMailsOff(User user) {
        addWithinLimit(MailKind.LOGIN_MAILS_OFF, user, "No more mails about new logins", """
                Mails about new logins to your account were switched off. This is the last one. You can switch them on
                again at any time.
                """ + IF_IT_WAS_NOT_YOU);
    }

    public void writeAuthenticatorCode(String email, UUID codeId) {
        outbox.addWithSecret(MailKind.AUTHENTICATOR_CODE, email, "Connect an authenticator app", codeId);
    }

    public void writeAuthenticatorSetUp(User user) {
        addWithinLimit(
                MailKind.AUTHENTICATOR_SET_UP,
                user,
                "Your account has an authenticator app now",
                """
                An authenticator app was connected with your account. Keep the recovery codes in a safe place, but not
                on the same phone: with one of them you can log in when the phone is lost. All other devices were logged
                out.
                """ + IF_IT_WAS_NOT_YOU);
    }

    public void writeAuthenticatorReplaced(User user) {
        addWithinLimit(
                MailKind.AUTHENTICATOR_REPLACED, user, "Your authenticator app was replaced", """
                Another authenticator app was connected with your account. The app and the recovery codes from before do
                not work any more. All other devices were logged out.
                """ + IF_IT_WAS_NOT_YOU);
    }

    public void writeAuthenticatorRemoved(User user) {
        addWithinLimit(
                MailKind.AUTHENTICATOR_REMOVED,
                user,
                "Your account has no authenticator app any more",
                """
                The authenticator app and its recovery codes were removed from your account. From now on the password is
                enough to log in.
                """ + IF_IT_WAS_NOT_YOU);
    }

    public void writeAuthenticatorRemovedByOwner(String email) {
        outbox.add(
                MailKind.AUTHENTICATOR_REMOVED,
                email,
                "Your account has no authenticator app any more",
                """
                We removed the authenticator app and its recovery codes from your account, and logged you out on all
                devices. You can log in with your password and set up an app again.
                """ + ASK_THE_OWNER);
    }

    public void writeRecoveryCodeUsed(User user, int left) {
        addWithinLimit(
                MailKind.RECOVERY_CODE_USED, user, "A recovery code was used", """
                Somebody used one of your recovery codes instead of the authenticator app. Codes that are left: %d
                If only a few are left, make new ones in your account.
                """.formatted(left) + IF_IT_WAS_NOT_YOU);
    }

    public void writeRecoveryCodesReplaced(User user) {
        addWithinLimit(MailKind.RECOVERY_CODES_REPLACED, user, "You have new recovery codes", """
                Somebody made new recovery codes for your account. The ones from before do not work any more.
                """ + IF_IT_WAS_NOT_YOU);
    }

    public void writeGoogleLoginCode(String email, UUID loginId) {
        outbox.addWithSecret(MailKind.GOOGLE_LOGIN_CODE, email, "Confirm your email", loginId);
    }

    /** @param passwordRemoved because nobody had confirmed the email before */
    public void writeGoogleLoginAdded(User user, boolean passwordRemoved) {
        String password = passwordRemoved
                ? "\nNobody had confirmed this email before, so we removed the old password and logged everybody out. You "
                        + "can\nchoose a new one with \"forgot password\".\n"
                : "";
        addWithinLimit(
                MailKind.GOOGLE_LOGIN_ADDED,
                user,
                "You can log in with Google now",
                """
                Somebody signed in with Google, and we connected that with your account. From now on both work.
                """ + password + IF_IT_WAS_NOT_YOU);
    }

    public void writeGoogleLoginRemoved(User user) {
        addWithinLimit(MailKind.GOOGLE_LOGIN_REMOVED, user, "A login with Google was removed", """
                An account at Google that could open your account was removed. All other devices were logged out.
                """ + IF_IT_WAS_NOT_YOU);
    }

    /** @throws ApplicationException if this user got too many of them already */
    public void writeAccountProofCode(User user, UUID codeId) {
        limits.require(user, MailKind.ACCOUNT_PROOF_CODE);
        outbox.addWithSecret(MailKind.ACCOUNT_PROOF_CODE, user.getEmail(), "Confirm a change of your account", codeId);
    }

    /**
     * Counts the same whether somebody has this email or not, or the limit would tell it.
     *
     * @param hasAccount then that person is told, and nobody gets a code
     * @throws ApplicationException if this user has asked too often
     */
    public void writeEmailChangeCode(User user, String newEmail, boolean hasAccount, UUID codeId) {
        limits.require(user, MailKind.EMAIL_CHANGE_CODE);
        if (hasAccount) {
            outbox.add(MailKind.ACCOUNT_EXISTS, newEmail, "You already have an account", """
                    Somebody tried to use your email for another account, but it already has one. Nothing has changed.

                    Was it you? Then log in with this email, or delete that account first. If it was not you, there is
                    nothing to do.
                    """);
        } else {
            outbox.addWithSecret(MailKind.EMAIL_CHANGE_CODE, newEmail, "Confirm your new email", codeId);
        }
    }

    /**
     * Never left out, because it may be the only sign that somebody takes the account over. Each one needs a code, and
     * those have a limit.
     */
    public void writeEmailChanged(String oldEmail) {
        outbox.add(MailKind.EMAIL_CHANGED, oldEmail, "Your account has another email now", """
                The email of your account was changed. From now on you log in with the new one, and mails go there. All
                other devices were logged out.

                It was not you? Then answer this mail at once. "Forgot password" does not work with this address any
                more.
                """);
    }

    public void writeAccountDeleted(User user) {
        addWithinLimit(MailKind.ACCOUNT_DELETED, user, "Your account is deleted", """
                Your account was deleted, and nobody can log in to it any more. We keep your old bookings and payments,
                because the cinemas need them. If money still has to come back to you, it does.

                You can make a new account with this email at any time. It will not show the old bookings.

                It was not you? Then answer this mail.
                """);
    }

    public void writePasswordLeaked(String email) {
        outbox.add(MailKind.PASSWORD_LEAKED, email, "Please change your password", """
                The password of your account is on a public list of leaked passwords. It leaked at some other website or
                program, not here, but people who try such lists can now log in as you.

                Please choose a new one: with "change password" in your account, or with "forgot password". Take one that
                you use nowhere else, and change it also where you use the old one.

                We looked for it when you logged in. Only a small part of its fingerprint left our server, never the
                password.
                """);
    }

    /** For everything that people cause themselves by using their account. The caller holds the lock on the user. */
    private void addWithinLimit(MailKind kind, User user, String subject, String body) {
        if (limits.allow(user, kind)) {
            outbox.add(kind, user.getEmail(), subject, body);
        }
    }

    /** No mail program may make a link of it, so only version numbers keep their dots. */
    private static String harmless(String device) {
        // Marks and the two joiners belong to the letters of Hindi, Tamil and others.
        String withoutSigns = device.replaceAll("[^\\p{L}\\p{M}\\p{N}\\u200C\\u200D .,;:()/_+-]", " ")
                .replaceAll("(?<!\\d)\\.|\\.(?!\\d)|//", " ");
        String text = NUMBER_ADDRESS
                .matcher(withoutSigns)
                .replaceAll(found ->
                        found.group(1) != null ? found.group() : found.group().replace(".", ". "))
                .replaceAll(" +", " ")
                .strip();
        return text.codePointCount(0, text.length()) <= LONGEST_DEVICE
                ? text
                : text.substring(0, text.offsetByCodePoints(0, LONGEST_DEVICE)) + "…";
    }

    public void writeRightsGiven(String email, Collection<Theater> theaters) {
        String names = theaters.stream()
                .map(theater -> Texts.withoutLinks(theater.getName()))
                .sorted()
                .collect(Collectors.joining(", "));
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
                """.formatted(Texts.withoutLinks(theater.getName())) + ASK_THE_OWNER);
    }

    public void writeNoLongerAdmin(String email) {
        outbox.add(MailKind.ADMIN_RIGHTS_TAKEN, email, "Your rights were changed", """
                Your account is no longer an admin account and was logged out. Your bookings stay.
                """ + ASK_THE_OWNER);
    }
}
