package com.ticketledger.config.properties;

import static org.assertj.core.api.Assertions.assertThat;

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

    /** The owner allows five minutes, so that nobody waits longer for a seat. */
    @Test
    void refusesMoreExtraTimeThanTheOwnerAllows() {
        assertThat(problemsWith("INR", Duration.ofMinutes(5))).isEmpty();
        assertThat(problemsWith("INR", Duration.ofMinutes(6))).hasSize(1);
    }

    @Test
    void holdLiesBetweenTheShortestAndTheLongestOne() {
        assertThat(problemsWithHold(10, 5, 15)).isEmpty();
        assertThat(problemsWithHold(5, 5, 15)).isEmpty();
        assertThat(problemsWithHold(15, 5, 15)).isEmpty();
        assertThat(problemsWithHold(4, 5, 15)).containsExactly("must lie between the shortest and the longest hold");
        assertThat(problemsWithHold(16, 5, 15)).containsExactly("must lie between the shortest and the longest hold");
    }

    /** Otherwise an admin could choose a time that the database refuses. */
    @Test
    void limitsOfAHoldAreNotWiderThanInTheDatabase() {
        assertThat(problemsWithHold(10, 4, 15)).hasSize(1);
        assertThat(problemsWithHold(10, 5, 16)).hasSize(1);
    }

    private static List<String> problemsWithHold(int hold, int shortest, int longest) {
        return problemsWith("INR", Duration.ofMinutes(1), hold, shortest, longest);
    }

    private static List<String> problemsWith(String currency) {
        return problemsWith(currency, Duration.ofMinutes(1));
    }

    private static List<String> problemsWith(String currency, Duration extraTime) {
        return problemsWith(currency, extraTime, 10, 5, 15);
    }

    private static List<String> problemsWith(String currency, Duration extraTime, int hold, int shortest, int longest) {
        Duration minute = Duration.ofMinutes(1);
        BookingProperties properties = new BookingProperties(
                Duration.ofMinutes(hold),
                Duration.ofMinutes(shortest),
                Duration.ofMinutes(longest),
                Currency.getInstance(currency),
                minute,
                new BookingProperties.Cleanup(minute, minute, extraTime, minute, minute, minute),
                new BookingProperties.Completion(minute, 1, minute, minute, minute));
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            return factory.getValidator().validate(properties).stream()
                    .map(ConstraintViolation::getMessage)
                    .toList();
        }
    }
}
