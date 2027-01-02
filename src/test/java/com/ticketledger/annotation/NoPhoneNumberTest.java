package com.ticketledger.annotation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import jakarta.validation.ConstraintValidatorContext;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class NoPhoneNumberTest {

    private final NoPhoneNumber.Validator validator = new NoPhoneNumber.Validator();

    @ParameterizedTest
    @NullSource
    @ValueSource(
            strings = {
                "2001: A Space Odyssey",
                "10,000 BC",
                "11-11-11",
                "Fahrenheit 9/11",
                "1941 / 1942: A Love Story",
                "3:10 to Yuma",
                "THX 1138 (Director's Cut, 2004)",
                "Blade Runner 2049 - 3D 48fps",
                "UFC 300",
                "ಕೆ.ಜಿ.ಎಫ್ ೨"
            })
    void realTitlesAreAllowed(String title) {
        assertThat(isValid(title)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Refund? 9876543210",
                "Call +91 98765 43210",
                "9.8.7.6.5.4.3.2.1.0",
                "Call ९८७६५४३२१०",
                "Call ９８７６５４３２１０",
                "Call ⑨⑧⑦⑥⑤④③②①⓪",
                "1 (800) 555-0199"
            })
    void phoneNumbersAreNot(String title) {
        assertThat(isValid(title)).isFalse();
    }

    private boolean isValid(String title) {
        return validator.isValid(title, mock(ConstraintValidatorContext.class));
    }
}
