package com.ticketledger.service.gateway;

import java.util.Optional;

import com.ticketledger.domain.enums.PaymentStatus;

public interface PaymentGateway {

    /**
     * Asks the provider to pay the money back. Only a repeat within 24 hours of the first call is safe, because the
     * provider may have forgotten the idempotency key after that.
     */
    RefundAnswer refund(RefundOrder order);

    /** @return empty if the provider has no refund that pays this order */
    Optional<RefundAnswer> findRefund(RefundOrder order);

    PaymentStatus verifyPaymentStatus(String providerTransactionId);
}
