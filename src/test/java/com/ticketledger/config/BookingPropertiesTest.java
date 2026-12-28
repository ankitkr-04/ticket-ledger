package com.ticketledger.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Currency;
import java.util.List;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;

import org.junit.jupiter.api.Test;

class BookingPropertiesTest {

    @Test
    void refusesACurrencyThatTheTablesWouldRound() {
        assertThat(problemsWith("INR")).isEmpty();
        assertThat(problemsWith("KWD")).containsExactly("must be a currency with at most two decimals");
    }

    private static List<String> problemsWith(String currency) {
        Duration minute = Duration.ofMinutes(1);
        BookingProperties properties = new BookingProperties(
                minute,
                BigDecimal.TEN,
                Currency.getInstance(currency),
                minute,
                new BookingProperties.Cleanup(minute, minute, minute, minute));
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            return factory.getValidator().validate(properties).stream()
                    .map(ConstraintViolation::getMessage)
                    .toList();
        }
    }
}
