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
import com.ticketledger.domain.event.CustomerRefundRefusedEvent;
import com.ticketledger.domain.event.MoneyBackThroughBankEvent;
import com.ticketledger.domain.event.SecondChargeRefundedEvent;
import com.ticketledger.domain.event.TicketOfCancelledShowEvent;
import com.ticketledger.service.mail.MailOutbox;
import com.ticketledger.util.Texts;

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

    /** Before the money is back, because these customers must not set out for the cinema. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void writeShowCancelled(TicketOfCancelledShowEvent event) {
        outbox.add(MailKind.SHOW_CANCELLED, event.userEmail(), "Your show is cancelled", """
                The cinema has cancelled this show, and your ticket is not valid any more.
                Reason: %s

                %s

                Your money is on its way: we pay all of it back, %s %s. You do not have to do anything, and we write
                again when it is paid.

                Booking: %s
                """.formatted(
                        Texts.oneLine(event.reason()),
                        ticketText.of(event.bookingId()),
                        event.amount().amount(),
                        event.amount().currency(),
                        event.bookingId()));
    }

    /** Must be plain: whoever thinks that the ticket is gone stays at home and loses the money. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void writeCustomerRefundRefused(CustomerRefundRefusedEvent event) {
        outbox.add(MailKind.REFUND_REFUSED, event.userEmail(), "Your ticket is still valid", """
                You wanted to cancel this booking, but the payment provider refused to pay %s %s back.
                No money was paid back, your booking is not cancelled, and your ticket is valid.

                %s

                Booking: %s
                """.formatted(
                        event.amount().amount(),
                        event.amount().currency(),
                        ticketText.of(event.bookingId()),
                        event.bookingId()));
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

    /** Must not say that we have paid: the bank has taken the money from us. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void writeMoneyBackThroughBank(MoneyBackThroughBankEvent event) {
        String text = event.isSecondCharge() ? """
                You were charged twice, and the second payment was disputed at your bank. The bank has given that
                money back to the card, so we do not pay it back again.
                Your booking %s has not changed.
                """ : """
                The payment for this booking was disputed at your bank, and the bank has given the money back to the
                card. So we do not pay it back again. You have no valid ticket for this booking.

                Booking: %s
                """;
        outbox.add(
                MailKind.MONEY_BACK_THROUGH_BANK,
                event.userEmail(),
                "Your bank has given your money back",
                text.formatted(event.bookingId()));
    }

    /** Runs also without a transaction, because an alert must not get lost for such a reason. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    public void writeAdminAlert(AdminAlertEvent event) {
        log.error("{}\n{}", event.subject(), event.message());
        String recipient = Objects.requireNonNullElse(event.adminEmail(), adminProperties.alertEmail());
        outbox.add(MailKind.ADMIN_ALERT, recipient, event.subject(), event.message());
    }
}
