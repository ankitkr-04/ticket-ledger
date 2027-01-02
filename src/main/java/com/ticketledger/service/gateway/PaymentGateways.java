package com.ticketledger.service.gateway;

import java.util.Map;

import org.springframework.stereotype.Component;

import com.ticketledger.config.properties.PaymentProperties;
import com.ticketledger.domain.enums.PaymentProvider;

/** Finds the gateway of a payment. A payment stays with the provider that it was made for. */
@Component
public final class PaymentGateways {

    private final Map<String, PaymentGateway> byProviderName;

    /** @param byProviderName Spring fills it with all gateways and the names of their beans */
    public PaymentGateways(Map<String, PaymentGateway> byProviderName, PaymentProperties properties) {
        this.byProviderName = byProviderName;
        of(properties.provider()); // A provider without a gateway stops the start, not the first customer.
    }

    public PaymentGateway of(PaymentProvider provider) {
        PaymentGateway gateway = byProviderName.get(provider.name());
        if (gateway == null) {
            throw new IllegalStateException("There is no gateway for the payment provider " + provider);
        }
        return gateway;
    }
}
