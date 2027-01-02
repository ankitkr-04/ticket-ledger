package com.ticketledger.config.properties;

import java.time.Duration;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * For what a listener does in the background after a commit: a mail, a refund, the bookings of a cancelled show.
 *
 * @param parallel most tasks that one server works on at the same time
 * @param waiting most tasks that wait for one of these places, in memory. Further ones are left to their job.
 * @param waitAtStop so long a stop waits for tasks that run. After that they are interrupted, and the job goes on.
 */
@Validated
@ConfigurationProperties("ticketledger.work-after-commit")
public record WorkAfterCommitProperties(
        @Positive int parallel,
        @Positive int waiting,
        @NotNull @DurationMin(millis = 1) Duration waitAtStop) {}
