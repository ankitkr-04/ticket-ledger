package com.ticketledger.dto.login;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.ReportAsSingleViolation;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** The form of a code from a mail. Something else is a mistake of the client and does not count as a try. */
@NotBlank @Pattern(regexp = "[0-9]{8}") @ReportAsSingleViolation
@Constraint(validatedBy = {})
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
public @interface EmailCode {
    String message() default "Code must have 8 digits";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
