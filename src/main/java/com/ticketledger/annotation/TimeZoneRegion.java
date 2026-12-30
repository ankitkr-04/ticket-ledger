package com.ticketledger.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.ZoneId;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import org.jspecify.annotations.Nullable;

/** A place such as Asia/Kolkata. An offset such as +05:30 is refused, because it does not know summer time. */
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.TYPE_USE})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = TimeZoneRegion.Validator.class)
public @interface TimeZoneRegion {

    String message() default "Time zone must be a region, for example Asia/Kolkata";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    final class Validator implements ConstraintValidator<TimeZoneRegion, String> {

        @Override
        public boolean isValid(@Nullable String value, ConstraintValidatorContext context) {
            // Java also knows offsets under the names Etc/GMT+5 and UTC.
            return value == null
                    || (value.contains("/")
                            && !value.startsWith("Etc/")
                            && ZoneId.getAvailableZoneIds().contains(value));
        }
    }
}
