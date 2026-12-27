package com.ticketledger.service;

import java.math.BigDecimal;
import java.util.UUID;

import org.springframework.stereotype.Service;

import lombok.extern.slf4j.Slf4j;

/** Writes emails to the log and takes as long as a mail server would. There is no real implementation yet. */
@Service
@Slf4j
public class MockEmailService implements EmailService {

    private static final int SMTP_LATENCY_MS = 1000;

    @Override
    public void sendBookingConfirmation(UUID bookingId, String userEmail, BigDecimal amount) {
        log.info("[Mock Email] Preparing confirmation for Booking ID: {}", bookingId);

        try {
            Thread.sleep(SMTP_LATENCY_MS);
            log.info("[Mock Email] Sent to {} for amount ${}", userEmail, amount);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("[Mock Email] Interrupted while sending email", e);
        }
    }

    @Override
    public void sendRefundNotification(UUID bookingId, String userEmail, BigDecimal amount) {
        log.warn("[Mock Email] Sending REFUND NOTICE for Booking ID: {}", bookingId);

        try {
            Thread.sleep(SMTP_LATENCY_MS);
            log.info(
                    "[Mock Email] To: {}, Subject: 'Booking Failed - Refund Initiated'. Amount: ${}",
                    userEmail,
                    amount);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("[Mock Email] Interrupted while sending refund email", e);
        }
    }

    @Override
    public void sendAdminAlert(String recipientEmail, String subject, String message) {
        log.error("[Mock Email] Admin alert To: {}, Subject: {}, Body: {}", recipientEmail, subject, message);
    }
}
