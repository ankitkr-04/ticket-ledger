package com.ticketledger.service;

import java.math.BigDecimal;
import java.util.UUID;

public interface EmailService {

    void sendBookingConfirmation(UUID bookingId, String userEmail, BigDecimal amount);

    void sendRefundNotification(UUID bookingId, String userEmail, BigDecimal amount);

    void sendAdminAlert(String recipientEmail, String subject, String message);
}
