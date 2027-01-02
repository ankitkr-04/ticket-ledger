package com.ticketledger.dto.login;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.ReportAsSingleViolation;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The rule for a password that is chosen now. Older ones can be shorter, so never use it at login. */
@NotBlank @Size(min = 15, max = 128) @ReportAsSingleViolation
@Constraint(validatedBy = {})
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
public @interface NewPassword {
    String message() default "Password must have between 15 and 128 characters";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
