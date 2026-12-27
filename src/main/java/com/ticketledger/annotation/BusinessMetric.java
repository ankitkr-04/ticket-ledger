package com.ticketledger.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Counts how often a method succeeds or fails, by reason and theatre, and times it. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface BusinessMetric {
    /** For example {@code business.booking.attempt}. */
    String name();

    boolean recordLatency() default true;
}
