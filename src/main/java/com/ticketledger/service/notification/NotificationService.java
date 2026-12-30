package com.ticketledger.service.notification;

import java.util.Objects;

import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.ticketledger.config.AdminProperties;
import com.ticketledger.domain.enums.MailKind;
import com.ticketledger.domain.event.AdminAlertEvent;
import com.ticketledger.domain.event.BookingConfirmedEvent;
import com.ticketledger.domain.event.BookingRefundEvent;
import com.ticketledger.domain.event.SecondChargeRefundedEvent;
import com.ticketledger.service.mail.MailOutbox;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Turns what has happened into mails. Each one is saved just before the commit of the change itself, so that there is
 * either both or neither.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class NotificationService {

    private final MailOutbox outbox;
    private final TicketText ticketText;
    private final AdminProperties adminProperties;

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void writeBookingConfirmation(BookingConfirmedEvent event) {
        String total = event.amount().amount() + " " + event.amount().currency();
        outbox.add(MailKind.BOOKING_CONFIRMED, event.userEmail(), "Your booking is confirmed", """
                Your payment of %s has arrived, and the seats are yours.

                %s
                Total: %s

                Booking: %s
                """.formatted(
                        total, ticketText.of(event.bookingId()), total, event.bookingId()));
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void writeRefundNotice(BookingRefundEvent event) {
        outbox.add(MailKind.MONEY_PAID_BACK, event.userEmail(), "Your money was paid back", """
                We have paid %s %s back to you. You have no valid ticket for this booking.

                Booking: %s
                """.formatted(
                        event.amount().amount(), event.amount().currency(), event.bookingId()));
    }

    /** The booking has not changed, so this must not sound as if a ticket was cancelled. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void writeSecondChargeRefunded(SecondChargeRefundedEvent event) {
        outbox.add(MailKind.SECOND_CHARGE_PAID_BACK, event.userEmail(), "You were charged twice", """
                The second payment of %s %s was paid back.
                Your booking %s has not changed.
                """.formatted(
                        event.amount().amount(), event.amount().currency(), event.bookingId()));
    }

    /** Runs also without a transaction, because an alert must not get lost for such a reason. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    public void writeAdminAlert(AdminAlertEvent event) {
        log.error("{}\n{}", event.subject(), event.message());
        String recipient = Objects.requireNonNullElse(event.adminEmail(), adminProperties.alertEmail());
        outbox.add(MailKind.ADMIN_ALERT, recipient, event.subject(), event.message());
    }
}
