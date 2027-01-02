package com.ticketledger.service.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import com.ticketledger.config.properties.AdminProperties;
import com.ticketledger.config.properties.OneTimeCodeProperties;
import com.ticketledger.config.properties.OneTimeCodeProperties.Cleanup;
import com.ticketledger.domain.entity.AdminInvitation;
import com.ticketledger.domain.entity.Theater;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.MailKind;
import com.ticketledger.domain.enums.ShowCancelReason;
import com.ticketledger.domain.event.BookingConfirmedEvent;
import com.ticketledger.domain.event.BookingRefundedEvent;
import com.ticketledger.domain.event.CustomerRefundRefusedEvent;
import com.ticketledger.domain.event.MoneyBackThroughBankEvent;
import com.ticketledger.domain.event.SecondChargeRefundedEvent;
import com.ticketledger.domain.event.TicketOfCancelledShowEvent;
import com.ticketledger.domain.repository.AdminInvitationRepository;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.BookingRepository.TicketShow;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.dto.common.Money;
import com.ticketledger.service.login.OneTimeCodes;
import com.ticketledger.service.mail.MailOutbox;
import com.ticketledger.service.mail.SecretTexts;

/**
 * Writes every kind of mail, with a link in every text that somebody else has typed. A new kind fails here until it is
 * added.
 */
class ForeignTextInMailsTest {

    private static final String EVIL = "Pay at https://www.evil.example/pay or\nhelp@evil.example, 192.0.2.1/pay";
    private static final Pattern LINK = Pattern.compile("//|\\\\\\\\|[^\\s.]\\.\\p{L}{2,}|(?:\\d{1,3}\\.){3}\\d");

    /** Written by our program for the owner and admins. Who adds foreign text to one has to treat it there. */
    private static final MailKind WRITTEN_ELSEWHERE = MailKind.ADMIN_ALERT;

    private static final UUID ID = UUID.randomUUID();
    private static final Money PRICE = new Money(new BigDecimal("250.00"), "INR");
    private static final String EMAIL = "anna@example.com";

    private final MailOutbox outbox = mock(MailOutbox.class);
    private final AccountMailLimits limits = mock(AccountMailLimits.class);
    private final BookingRepository bookings = mock(BookingRepository.class);
    private final OneTimeCodes codes = mock(OneTimeCodes.class);
    private final AdminInvitationRepository invitations = mock(AdminInvitationRepository.class);

    private final AccountMails account = new AccountMails(outbox, limits);
    private final NotificationService bookingMails = new NotificationService(
            outbox,
            new TicketText(bookings, mock(BookingSeatRepository.class)),
            new AdminProperties(new UUID(0, 0), "alerts@cinema.test"));
    private final SecretTexts secrets = new SecretTexts(
            codes,
            new OneTimeCodeProperties(
                    Duration.ofMinutes(15),
                    5,
                    Duration.ofDays(1),
                    new Cleanup(Duration.ofHours(1), Duration.ZERO, Duration.ofMinutes(1))),
            invitations);

    private final User user = new User();
    private final Theater theater = new Theater();

    @BeforeEach
    void everybodyWritesLinks() {
        user.setEmail(EMAIL);
        user.setFullName(EVIL);
        theater.setName(EVIL);
        theater.setCity(EVIL);
        when(limits.allow(any(), any())).thenReturn(true);
        when(bookings.findShowOfTicket(any()))
                .thenReturn(new TicketShow(EVIL, EVIL, EVIL, EVIL, EVIL, Instant.now(), "Asia/Kolkata"));
        when(codes.renew(any())).thenReturn(Optional.of("123456"));
        var invitation = new AdminInvitation();
        invitation.setNote(EVIL);
        invitation.setExpiresAt(Instant.now().plus(Duration.ofDays(1)));
        when(invitations.findByIdWithLock(any())).thenReturn(Optional.of(invitation));
    }

    @Test
    void noMailHoldsALinkOfSomebodyElse() {
        Map<MailKind, List<Runnable>> mails = allMails();
        assertThat(EnumSet.complementOf(EnumSet.of(WRITTEN_ELSEWHERE))).isEqualTo(mails.keySet());

        mails.values().forEach(writers -> writers.forEach(Runnable::run));

        var kind = ArgumentCaptor.forClass(MailKind.class);
        var subject = ArgumentCaptor.forClass(String.class);
        var body = ArgumentCaptor.forClass(String.class);
        verify(outbox, atLeast(1)).add(kind.capture(), any(), subject.capture(), body.capture());
        for (int i = 0; i < kind.getAllValues().size(); i++) {
            assertNoLink(kind.getAllValues().get(i), subject.getAllValues().get(i));
            assertNoLink(kind.getAllValues().get(i), body.getAllValues().get(i));
        }
        var secretKind = ArgumentCaptor.forClass(MailKind.class);
        var secretSubject = ArgumentCaptor.forClass(String.class);
        verify(outbox, atLeast(1)).addWithSecret(secretKind.capture(), any(), secretSubject.capture(), any());
        for (int i = 0; i < secretKind.getAllValues().size(); i++) {
            assertNoLink(
                    secretKind.getAllValues().get(i),
                    secretSubject.getAllValues().get(i));
            assertNoLink(
                    secretKind.getAllValues().get(i),
                    secrets.write(secretKind.getAllValues().get(i), ID).orElseThrow());
        }
        var written = EnumSet.copyOf(kind.getAllValues());
        written.addAll(secretKind.getAllValues());
        assertThat(written).as("each one was really written").isEqualTo(mails.keySet());
    }

    /** A version has the same form as the address of a computer. It stands behind the name of a program. */
    @ParameterizedTest
    @CsvSource({
        "192.0.2.1/pay, 192. 0. 2. 1/pay",
        "http://192.0.2.1:80, http: 192. 0. 2. 1:80",
        "Chrome/192.0.2.1/pay, Chrome/192. 0. 2. 1/pay",
        "Chrome/149.0.0.0 Safari/537.36, Chrome/149.0.0.0 Safari/537.36",
        "App/1.2.3.4, App/1.2.3.4"
    })
    void deviceCannotNameTheAddressOfAComputer(String device, String expected) {
        assertThat(mailAbout(device)).contains("calls itself: \"" + expected + "\"");
    }

    @ParameterizedTest
    @CsvSource({"विक्रम का फ़ोन, विक्रम का फ़ोन", "விக்ரம் evil.com, விக்ரம் evil com", "क्\u200Dष 1.2, क्\u200Dष 1.2"})
    void nameOfADeviceKeepsTheSignsOfItsScript(String device, String expected) {
        assertThat(mailAbout(device)).contains("calls itself: \"" + expected + "\"");
    }

    private String mailAbout(String device) {
        account.writeNewLogin(user, device, Instant.now());

        var body = ArgumentCaptor.forClass(String.class);
        verify(outbox).add(any(), any(), any(), body.capture());
        return body.getValue();
    }

    private static void assertNoLink(MailKind kind, String text) {
        assertThat(LINK.matcher(text).results().map(found -> found.group()))
                .as("%s: %s", kind, text)
                .isEmpty();
    }

    private Map<MailKind, List<Runnable>> allMails() {
        var mails = new EnumMap<MailKind, List<Runnable>>(MailKind.class);
        mails.put(
                MailKind.BOOKING_CONFIRMED,
                List.of(() -> bookingMails.writeBookingConfirmation(
                        new BookingConfirmedEvent(ID, EMAIL, PRICE, Instant.now()))));
        mails.put(
                MailKind.MONEY_PAID_BACK,
                List.of(() -> bookingMails.writeRefundNotice(
                        new BookingRefundedEvent(ID, EMAIL, PRICE, EVIL, Instant.now()))));
        mails.put(
                MailKind.SECOND_CHARGE_PAID_BACK,
                List.of(() -> bookingMails.writeSecondChargeRefunded(new SecondChargeRefundedEvent(ID, EMAIL, PRICE))));
        mails.put(
                MailKind.MONEY_BACK_THROUGH_BANK,
                List.of(() -> bookingMails.writeMoneyBackThroughBank(
                        new MoneyBackThroughBankEvent(ID, EMAIL, PRICE, false))));
        mails.put(
                MailKind.SHOW_CANCELLED,
                List.of(() -> bookingMails.writeShowCancelled(
                        new TicketOfCancelledShowEvent(ID, EMAIL, PRICE, ShowCancelReason.OTHER))));
        mails.put(
                MailKind.REFUND_REFUSED,
                List.of(() ->
                        bookingMails.writeCustomerRefundRefused(new CustomerRefundRefusedEvent(ID, EMAIL, PRICE))));
        mails.put(MailKind.REGISTRATION_CODE, List.of(() -> account.writeRegistrationCode(EMAIL, ID)));
        mails.put(
                MailKind.ACCOUNT_EXISTS,
                List.of(
                        () -> account.writeAccountExists(EMAIL),
                        () -> account.writeEmailChangeCode(user, EMAIL, true, ID)));
        mails.put(MailKind.PASSWORD_RESET_CODE, List.of(() -> account.writePasswordResetCode(EMAIL, ID)));
        mails.put(MailKind.ADMIN_INVITATION, List.of(() -> account.writeInvitation(EMAIL, ID)));
        mails.put(MailKind.PASSWORD_CHANGED, List.of(() -> account.writePasswordChanged(user)));
        mails.put(MailKind.PASSWORD_RESET, List.of(() -> account.writePasswordReset(user, true)));
        mails.put(MailKind.TOKEN_REUSED, List.of(() -> account.writeTokenReused(user)));
        mails.put(
                MailKind.ADMIN_RIGHTS_GIVEN, List.of(() -> account.writeRightsGiven(EMAIL, List.of(theater, theater))));
        mails.put(
                MailKind.ADMIN_RIGHTS_TAKEN,
                List.of(() -> account.writeRightsTaken(EMAIL, theater), () -> account.writeNoLongerAdmin(EMAIL)));
        mails.put(MailKind.NEW_LOGIN, List.of(() -> account.writeNewLogin(user, EVIL, Instant.now())));
        mails.put(MailKind.LOGIN_MAILS_OFF, List.of(() -> account.writeLoginMailsOff(user)));
        mails.put(MailKind.AUTHENTICATOR_CODE, List.of(() -> account.writeAuthenticatorCode(EMAIL, ID)));
        mails.put(MailKind.AUTHENTICATOR_SET_UP, List.of(() -> account.writeAuthenticatorSetUp(user)));
        mails.put(MailKind.AUTHENTICATOR_REPLACED, List.of(() -> account.writeAuthenticatorReplaced(user)));
        mails.put(
                MailKind.AUTHENTICATOR_REMOVED,
                List.of(
                        () -> account.writeAuthenticatorRemoved(user),
                        () -> account.writeAuthenticatorRemovedByOwner(EMAIL)));
        mails.put(MailKind.RECOVERY_CODE_USED, List.of(() -> account.writeRecoveryCodeUsed(user, 3)));
        mails.put(MailKind.RECOVERY_CODES_REPLACED, List.of(() -> account.writeRecoveryCodesReplaced(user)));
        mails.put(MailKind.GOOGLE_LOGIN_CODE, List.of(() -> account.writeGoogleLoginCode(EMAIL, ID)));
        mails.put(MailKind.GOOGLE_LOGIN_ADDED, List.of(() -> account.writeGoogleLoginAdded(user, true)));
        mails.put(MailKind.GOOGLE_LOGIN_REMOVED, List.of(() -> account.writeGoogleLoginRemoved(user)));
        mails.put(MailKind.PASSWORD_LEAKED, List.of(() -> account.writePasswordLeaked(EMAIL)));
        mails.put(MailKind.ACCOUNT_PROOF_CODE, List.of(() -> account.writeAccountProofCode(user, ID)));
        mails.put(MailKind.EMAIL_CHANGE_CODE, List.of(() -> account.writeEmailChangeCode(user, EMAIL, false, ID)));
        mails.put(MailKind.EMAIL_CHANGED, List.of(() -> account.writeEmailChanged(EMAIL)));
        mails.put(MailKind.ACCOUNT_DELETED, List.of(() -> account.writeAccountDeleted(user)));
        return mails;
    }
}
