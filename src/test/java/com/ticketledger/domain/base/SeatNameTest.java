package com.ticketledger.domain.base;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.ticketledger.exception.ApplicationException;

class SeatNameTest {

    @Test
    void readsRowAndNumber() {
        assertThat(SeatName.parse("F12")).isEqualTo(new SeatName("F", 12)).hasToString("F12");
        assertThat(SeatName.parse("AB999")).isEqualTo(new SeatName("AB", 999));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "F", "12", "f12", "F0", "F012", "F1000", "ABC1", "F12 ", "F12\n", "F-1", "F1A", "F١"})
    void refusesAnythingElse(String name) {
        assertThatThrownBy(() -> SeatName.parse(name))
                .isInstanceOf(ApplicationException.class)
                .as("the field and the text that the client reads in errors")
                .hasMessage("seats: " + SeatName.EXPLANATION);
    }
}
