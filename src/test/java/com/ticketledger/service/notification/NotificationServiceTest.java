package com.ticketledger.service.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.ticketledger.config.properties.AdminProperties;
import com.ticketledger.domain.enums.MailKind;
import com.ticketledger.domain.event.AdminAlertEvent;
import com.ticketledger.domain.event.BookingConfirmedEvent;
import com.ticketledger.domain.event.BookingRefundedEvent;
import com.ticketledger.domain.event.SecondChargeRefundedEvent;
import com.ticketledger.dto.common.Money;
import com.ticketledger.service.mail.MailOutbox;

@ExtendWith(OutputCaptureExtension.class)
class NotificationServiceTest {

    private static final Money PRICE = new Money(new BigDecimal("250.00"), "INR");
    private static final UUID BOOKING = UUID.randomUUID();

    private final MailOutbox outbox = mock(MailOutbox.class);
    private final TicketText ticketText = mock(TicketText.class);
    private final NotificationService notifications =
            new NotificationService(outbox, ticketText, new AdminProperties(new UUID(0, 0), "alerts@cinema.test"));

    @Test
    void customersReadTheCurrencyAndThatTheMoneyIsBack() {
        notifications.writeBookingConfirmation(
                new BookingConfirmedEvent(BOOKING, "anna@example.com", PRICE, Instant.now()));
        notifications.writeRefundNotice(
                new BookingRefundedEvent(BOOKING, "ben@example.com", PRICE, "Internal reason", Instant.now()));

        assertThat(textOf(MailKind.BOOKING_CONFIRMED, "anna@example.com"))
                .contains("250.00 INR")
                .contains(BOOKING.toString())
                .doesNotContain("$");
        assertThat(textOf(MailKind.MONEY_PAID_BACK, "ben@example.com"))
                .contains("Your money was paid back")
                .contains("250.00 INR")
                .doesNotContain("$")
                .doesNotContain("Internal reason");
    }

    /** The customer still has the ticket, and must not stay at home because of this email. */
    @Test
    void emailAboutASecondChargeDoesNotSoundLikeACancelledTicket() {
        notifications.writeSecondChargeRefunded(new SecondChargeRefundedEvent(BOOKING, "anna@example.com", PRICE));

        assertThat(textOf(MailKind.SECOND_CHARGE_PAID_BACK, "anna@example.com"))
                .contains("250.00 INR")
                .contains("Your booking " + BOOKING + " has not changed")
                .doesNotContainIgnoringCase("cancel");
    }

    @Test
    void alertGoesToTheAdminItBelongsTo() {
        notifications.writeAdminAlert(new AdminAlertEvent("admin@cinema.test", "Refund refused", "Why"));

        verify(outbox).add(MailKind.ADMIN_ALERT, "admin@cinema.test", "Refund refused", "Why");
    }

    @Test
    void alertOfNobodyGoesToTheGeneralAddressAndToTheLog(CapturedOutput output) {
        notifications.writeAdminAlert(new AdminAlertEvent(null, "Money owed", "Why"));

        verify(outbox).add(MailKind.ADMIN_ALERT, "alerts@cinema.test", "Money owed", "Why");
        assertThat(output).contains("ERROR").contains("Money owed");
    }

    /** Subject and body. */
    private String textOf(MailKind kind, String recipient) {
        var subject = ArgumentCaptor.forClass(String.class);
        var body = ArgumentCaptor.forClass(String.class);
        verify(outbox).add(eq(kind), eq(recipient), subject.capture(), body.capture());
        return subject.getValue() + "\n" + body.getValue();
    }
}
