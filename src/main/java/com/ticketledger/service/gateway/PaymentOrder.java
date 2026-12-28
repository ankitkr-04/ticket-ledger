package com.ticketledger.service.gateway;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * What the customer shall pay.
 *
 * @param idempotencyKey the same for every call that opens this payment, so that there is only one
 */
public record PaymentOrder(UUID paymentId, BigDecimal amount, String currency, String idempotencyKey) {}
