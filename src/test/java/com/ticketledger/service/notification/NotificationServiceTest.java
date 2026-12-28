package com.ticketledger.service.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.ticketledger.config.AdminProperties;
import com.ticketledger.domain.event.AdminAlertEvent;
import com.ticketledger.domain.event.BookingConfirmedEvent;
import com.ticketledger.domain.event.BookingRefundEvent;
import com.ticketledger.domain.event.SecondChargeRefundedEvent;
import com.ticketledger.dto.Money;
import com.ticketledger.service.EmailService;
import com.ticketledger.service.MockEmailService;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;

@ExtendWith(OutputCaptureExtension.class)
class NotificationServiceTest {

    private static final AdminProperties ADMIN = new AdminProperties(new UUID(0, 0), "alerts@cinema.test");
    private static final Money PRICE = new Money(new BigDecimal("250.00"), "INR");

    private static final Logger MOCK_EMAIL_LOG = (Logger) LoggerFactory.getLogger(MockEmailService.class);

    private final EmailService emailService = mock(EmailService.class);

    /** Another test class may have silenced it: the level belongs to the whole JVM. */
    @BeforeEach
    void showInfo() {
        MOCK_EMAIL_LOG.setLevel(Level.INFO);
    }

    @AfterEach
    void restoreLevel() {
        MOCK_EMAIL_LOG.setLevel(null);
    }

    @Test
    void customersReadTheCurrencyAndThatTheMoneyIsBack(CapturedOutput output) {
        var notifications = new NotificationService(new MockEmailService(), ADMIN);

        notifications.sendBookingConfirmation(
                new BookingConfirmedEvent(UUID.randomUUID(), "anna@example.com", PRICE, Instant.now()));
        notifications.sendRefundNotification(
                new BookingRefundEvent(UUID.randomUUID(), "ben@example.com", PRICE, "Broken", Instant.now()));

        assertThat(output)
                .contains("Sent to anna@example.com for 250.00 INR")
                .contains("ben@example.com, Subject: 'Your money was paid back'. Amount: 250.00 INR")
                .doesNotContain("$");
    }

    /** The customer still has the ticket, and must not stay at home because of this email. */
    @Test
    void emailAboutASecondChargeDoesNotSoundLikeACancelledTicket(CapturedOutput output) {
        UUID booking = UUID.randomUUID();

        new NotificationService(new MockEmailService(), ADMIN)
                .sendSecondChargeRefunded(new SecondChargeRefundedEvent(booking, "anna@example.com", PRICE));

        assertThat(output)
                .contains("anna@example.com")
                .contains("250.00 INR")
                .contains("Your booking " + booking + " has not changed")
                .doesNotContainIgnoringCase("cancel");
    }

    @Test
    void alertGoesToTheAdminItBelongsTo() {
        new NotificationService(emailService, ADMIN)
                .sendAdminAlert(new AdminAlertEvent("admin@cinema.test", "Refund refused", "Why"));

        verify(emailService).sendAdminAlert("admin@cinema.test", "Refund refused", "Why");
    }

    @Test
    void alertOfNobodyGoesToTheGeneralAddressAndToTheLog(CapturedOutput output) {
        new NotificationService(emailService, ADMIN).sendAdminAlert(new AdminAlertEvent(null, "Money owed", "Why"));

        verify(emailService).sendAdminAlert(eq("alerts@cinema.test"), eq("Money owed"), eq("Why"));
        assertThat(output).contains("ERROR").contains("Money owed");
    }
}
