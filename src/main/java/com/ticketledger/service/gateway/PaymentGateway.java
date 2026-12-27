package com.ticketledger.service.gateway;

import java.math.BigDecimal;

import com.ticketledger.domain.enums.PaymentStatus;

public interface PaymentGateway {

    /** @param idempotencyKey the same for every attempt of one refund, so that it is paid once */
    GatewayRefund refundPayment(String providerTransactionId, BigDecimal amount, String idempotencyKey);

    PaymentStatus verifyPaymentStatus(String providerTransactionId);
}
