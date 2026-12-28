package com.ticketledger.service.gateway;

import java.util.Optional;

/**
 * One payment provider, in words that all providers share. The bean is named like its
 * {@link com.ticketledger.domain.enums.PaymentProvider}, see {@link PaymentGateways}. Never call it inside a
 * transaction.
 */
public interface PaymentGateway {

    /** Safe to repeat with the same order: the provider then names the same payment. */
    OpeningAnswer open(PaymentOrder order);

    /** Does not throw: whatever goes wrong is UNKNOWN. */
    ProviderPayment lookUp(String providerTransactionId);

    /**
     * Asks that no money can come any more. Does not throw.
     *
     * @return what the payment is now. Only CLOSED means that it worked.
     */
    ProviderPayment close(String providerTransactionId);

    /**
     * Asks the provider to pay the money back. Only a repeat within 24 hours of the first call is safe, because the
     * provider may have forgotten the idempotency key after that.
     */
    RefundAnswer refund(RefundOrder order);

    /** @return empty if the provider has no refund that pays this order */
    Optional<RefundAnswer> findRefund(RefundOrder order);
}
