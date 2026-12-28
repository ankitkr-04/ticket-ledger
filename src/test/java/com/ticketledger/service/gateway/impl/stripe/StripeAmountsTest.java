package com.ticketledger.service.gateway.impl.stripe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class StripeAmountsTest {

    @ParameterizedTest
    @CsvSource({"250.50, INR, 25050", "250.00, JPY, 250", "250.00, ISK, 25000", "250.50, inr, 25050"})
    void usesTheDecimalsThatStripeExpects(BigDecimal amount, String currency, long atStripe) {
        assertThat(StripeAmounts.toSmallestUnit(amount, currency)).isEqualTo(atStripe);
        assertThat(StripeAmounts.fromSmallestUnit(atStripe, currency)).isEqualByComparingTo(amount);
    }

    @Test
    void refusesWhatWouldHaveToBeRounded() {
        assertThatThrownBy(() -> StripeAmounts.fromSmallestUnit(1234, "KWD"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> StripeAmounts.toSmallestUnit(new BigDecimal("250.50"), "JPY"))
                .isInstanceOf(ArithmeticException.class);
    }
}
