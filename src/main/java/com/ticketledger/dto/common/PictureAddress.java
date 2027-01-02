package com.ticketledger.dto.common;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.ticketledger.annotation.NoControlCharacters;

/** The address of a picture that a client shows. We never open it. */
@Size(max = 2000, message = "Address of the picture must have at most 2000 characters") @Pattern(regexp = "https://\\S+", message = "Address of the picture must begin with https://") @NoControlCharacters
@Constraint(validatedBy = {})
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.TYPE_USE})
@Retention(RetentionPolicy.RUNTIME)
public @interface PictureAddress {
    String message() default "Address of the picture is not valid";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
