package com.ticketledger.service.gateway.stripe;

import java.util.Set;

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.enums.PaymentFault;

/** Says who caused that a payment failed, from the codes on https://docs.stripe.com/declines/codes. */
final class StripeFaults {

    private static final Set<String> CUSTOMER = Set.of(
            "card_velocity_exceeded",
            "expired_card",
            "incorrect_address",
            "incorrect_cvc",
            "incorrect_number",
            "incorrect_pin",
            "incorrect_zip",
            "insufficient_funds",
            "invalid_cvc",
            "invalid_expiry_month",
            "invalid_expiry_year",
            "invalid_number",
            "invalid_pin",
            "lost_card",
            "pin_try_exceeded",
            "stolen_card",
            "withdrawal_count_limit_exceeded");

    private static final Set<String> BANK = Set.of(
            "call_issuer",
            "card_not_supported",
            "currency_not_supported",
            "do_not_honor",
            "do_not_try_again",
            "issuer_not_available",
            "new_account_information_available",
            "no_action_taken",
            "not_permitted",
            "restricted_card",
            "service_not_allowed",
            "transaction_not_allowed",
            "try_again_later");

    private static final Set<String> SYSTEM_CODES = Set.of("processing_error", "testmode_decline");
    private static final Set<String> SYSTEM_TYPES = Set.of("api_error", "idempotency_error", "invalid_request_error");

    private StripeFaults() {}

    /**
     * Codes that say no reason, such as {@code generic_decline}, or that can have several, such as a failed check of
     * the bank, are UNKNOWN on purpose: a wrong blame would hide an outage.
     */
    static PaymentFault of(@Nullable String errorType, @Nullable String code) {
        if (code != null) {
            if (CUSTOMER.contains(code)) {
                return PaymentFault.CUSTOMER;
            }
            if (BANK.contains(code)) {
                return PaymentFault.BANK;
            }
            if (SYSTEM_CODES.contains(code)) {
                return PaymentFault.SYSTEM;
            }
        }
        return errorType != null && SYSTEM_TYPES.contains(errorType) ? PaymentFault.SYSTEM : PaymentFault.UNKNOWN;
    }
}
