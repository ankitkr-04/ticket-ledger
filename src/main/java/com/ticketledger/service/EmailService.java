package com.ticketledger.service;

import java.util.UUID;

import com.ticketledger.dto.Money;

public interface EmailService {

    void sendBookingConfirmation(UUID bookingId, String userEmail, Money amount);

    void sendRefundNotification(UUID bookingId, String userEmail, Money amount);

    /** The booking has not changed, so this must not sound as if a ticket was cancelled. */
    void sendSecondChargeRefunded(UUID bookingId, String userEmail, Money amount);

    void sendAdminAlert(String recipientEmail, String subject, String message);
}
