package com.ticketledger.config.properties;

import java.time.Duration;

import jakarta.validation.constraints.NotNull;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param remindBefore so long before the deadline the owner is reminded of a dispute that nobody has answered
 * @param interval pause between two runs of the job that reminds
 * @param lockAtLeastFor shortest time one server keeps the job lock
 * @param lockAtMostFor time after which the job lock of a crashed server is released
 */
@Validated
@ConfigurationProperties("ticketledger.dispute")
public record DisputeProperties(
        @NotNull @DurationMin(hours = 1) Duration remindBefore,
        @NotNull @DurationMin(seconds = 1) Duration interval,
        @NotNull @DurationMin Duration lockAtLeastFor,
        @NotNull @DurationMin(seconds = 1) Duration lockAtMostFor) {}
