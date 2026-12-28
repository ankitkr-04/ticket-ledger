package com.ticketledger.service;

import java.util.UUID;

import org.springframework.stereotype.Service;

import com.ticketledger.dto.Money;

import lombok.extern.slf4j.Slf4j;

/** Writes emails to the log and takes as long as a mail server would. There is no real implementation yet. */
@Service
@Slf4j
public class MockEmailService implements EmailService {

    private static final int SMTP_LATENCY_MS = 1000;

    @Override
    public void sendBookingConfirmation(UUID bookingId, String userEmail, Money amount) {
        log.info("[Mock Email] Preparing confirmation for Booking ID: {}", bookingId);

        try {
            Thread.sleep(SMTP_LATENCY_MS);
            log.info("[Mock Email] Sent to {} for {} {}", userEmail, amount.amount(), amount.currency());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("[Mock Email] Interrupted while sending email", e);
        }
    }

    @Override
    public void sendRefundNotification(UUID bookingId, String userEmail, Money amount) {
        log.warn("[Mock Email] Sending REFUND NOTICE for Booking ID: {}", bookingId);

        try {
            Thread.sleep(SMTP_LATENCY_MS);
            log.info(
                    "[Mock Email] To: {}, Subject: 'Your money was paid back'. Amount: {} {}",
                    userEmail,
                    amount.amount(),
                    amount.currency());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("[Mock Email] Interrupted while sending refund email", e);
        }
    }

    @Override
    public void sendSecondChargeRefunded(UUID bookingId, String userEmail, Money amount) {
        log.info(
                "[Mock Email] To: {}, Subject: 'You were charged twice'. The second payment of {} {} was paid back."
                        + " Your booking {} has not changed.",
                userEmail,
                amount.amount(),
                amount.currency(),
                bookingId);
    }

    @Override
    public void sendAdminAlert(String recipientEmail, String subject, String message) {
        log.error("[Mock Email] Admin alert To: {}, Subject: {}, Body: {}", recipientEmail, subject, message);
    }
}
