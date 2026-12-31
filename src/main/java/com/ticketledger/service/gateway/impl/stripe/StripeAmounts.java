package com.ticketledger.service.gateway.impl.stripe;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Locale;
import java.util.Set;

/** Stripe counts money in the smallest unit of a currency: 250.00 INR are 25000, and 250 JPY are 250. */
final class StripeAmounts {

    private static final int DECIMALS_IN_OUR_TABLES = 2;

    /** Have no decimals, but Stripe still wants two. */
    private static final Set<String> SENT_WITH_TWO_DECIMALS = Set.of("ISK", "UGX");

    private StripeAmounts() {}

    static long toSmallestUnit(BigDecimal amount, String currency) {
        return amount.movePointRight(decimalsOf(currency)).longValueExact();
    }

    static BigDecimal fromSmallestUnit(long amount, String currency) {
        return BigDecimal.valueOf(amount, decimalsOf(currency));
    }

    /** For money that we only tell people about: also in a currency that {@link #fromSmallestUnit} refuses. */
    static BigDecimal fromSmallestUnitToRead(long amount, String currency) {
        String code = currency.toUpperCase(Locale.ROOT);
        int decimals = SENT_WITH_TWO_DECIMALS.contains(code)
                ? 2
                : Currency.getInstance(code).getDefaultFractionDigits();
        return BigDecimal.valueOf(amount, Math.max(decimals, 0));
    }

    /** @throws IllegalArgumentException if our tables would round amounts of this currency, or nobody knows it */
    private static int decimalsOf(String currency) {
        String code = currency.toUpperCase(Locale.ROOT);
        if (SENT_WITH_TWO_DECIMALS.contains(code)) {
            return 2;
        }
        int decimals = Currency.getInstance(code).getDefaultFractionDigits();
        if (decimals < 0 || decimals > DECIMALS_IN_OUR_TABLES) {
            throw new IllegalArgumentException("Amounts in " + code + " cannot be stored");
        }
        return decimals;
    }
}
