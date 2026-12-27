package com.ticketledger.api.docs;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.http.HttpStatus;

import com.ticketledger.exception.ErrorCode;

/** Documents one way in which an operation can fail. Shown in Swagger, without effect at run time. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Repeatable(ApiErrors.class)
public @interface ApiError {

    HttpStatus status();

    ErrorCode code();

    String when();
}
