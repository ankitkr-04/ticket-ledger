package com.ticketledger.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import org.jspecify.annotations.Nullable;

/** Belongs on every text that people write. PostgreSQL cannot save U+0000, and nobody sees the others in a name. */
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.TYPE_USE})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = NoControlCharacters.Validator.class)
public @interface NoControlCharacters {

    String message() default "Control characters are not allowed";

    /** For a text of several lines. */
    boolean exceptLineBreaks() default false;

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    final class Validator implements ConstraintValidator<NoControlCharacters, String> {

        private boolean exceptLineBreaks;

        @Override
        public void initialize(NoControlCharacters annotation) {
            exceptLineBreaks = annotation.exceptLineBreaks();
        }

        @Override
        public boolean isValid(@Nullable String value, ConstraintValidatorContext context) {
            return value == null || value.chars().noneMatch(this::isForbidden);
        }

        private boolean isForbidden(int character) {
            boolean isLineBreak = character == '\n' || character == '\r';
            return Character.isISOControl(character) && !(exceptLineBreaks && isLineBreak);
        }
    }
}
