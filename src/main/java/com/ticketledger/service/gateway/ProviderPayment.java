package com.ticketledger.service.gateway;

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.dto.Money;

/**
 * A payment as the payment provider knows it.
 *
 * @param received what the customer has really paid; null unless the payment succeeded
 */
public record ProviderPayment(
        PaymentStatus status, @Nullable Money received) {}
