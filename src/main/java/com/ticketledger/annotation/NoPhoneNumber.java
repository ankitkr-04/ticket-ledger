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

/**
 * Belongs on a name that an admin writes and customers read in our mails. Mail programs make phone numbers clickable,
 * and nobody can take them out of a name afterwards without harming real ones. Counts digits of every script.
 */
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.TYPE_USE})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = NoPhoneNumber.Validator.class)
public @interface NoPhoneNumber {

    /** A mobile number in India has 10. */
    int MOST_DIGITS = 9;

    String message() default
            "At most " + MOST_DIGITS
                    + " digits are allowed, because customers read this in our mails and it could be a phone number";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    final class Validator implements ConstraintValidator<NoPhoneNumber, String> {

        @Override
        public boolean isValid(@Nullable String value, ConstraintValidatorContext context) {
            return value == null
                    || value.codePoints().filter(Validator::isDigit).count() <= MOST_DIGITS;
        }

        /** Also one in a circle or a small raised one. */
        private static boolean isDigit(int character) {
            return Character.isDigit(character) || Character.getType(character) == Character.OTHER_NUMBER;
        }
    }
}
