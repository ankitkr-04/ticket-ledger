package com.ticketledger.service.notification;

import java.util.Objects;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.ticketledger.config.AdminProperties;
import com.ticketledger.domain.event.AdminAlertEvent;
import com.ticketledger.domain.event.BookingConfirmedEvent;
import com.ticketledger.domain.event.BookingRefundEvent;
import com.ticketledger.domain.event.SecondChargeRefundedEvent;
import com.ticketledger.service.EmailService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class NotificationService {

    private final EmailService emailService;
    private final AdminProperties adminProperties;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void sendBookingConfirmation(BookingConfirmedEvent event) {
        emailService.sendBookingConfirmation(event.bookingId(), event.userEmail(), event.amount());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void sendRefundNotification(BookingRefundEvent event) {
        emailService.sendRefundNotification(event.bookingId(), event.userEmail(), event.amount());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void sendSecondChargeRefunded(SecondChargeRefundedEvent event) {
        emailService.sendSecondChargeRefunded(event.bookingId(), event.userEmail(), event.amount());
    }

    /** Runs also without a transaction, because an alert must not get lost for such a reason. */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void sendAdminAlert(AdminAlertEvent event) {
        log.error("{}\n{}", event.subject(), event.message());
        String recipient = Objects.requireNonNullElse(event.adminEmail(), adminProperties.alertEmail());
        emailService.sendAdminAlert(recipient, event.subject(), event.message());
    }
}
