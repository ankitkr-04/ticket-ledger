package com.ticketledger.config.properties;

import jakarta.validation.constraints.NotBlank;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The user of the database that the application logs in with. Migrations run as another one, who owns the tables.
 */
@Validated
@ConfigurationProperties("ticketledger.database")
public record DatabaseProperties(
        @NotBlank(message = "must not be empty. Set DB_APP_USER, or leave the line out for ticketledger_app") String applicationUser,

        @NotBlank(
                message =
                        "must not be empty. Set DB_APP_PASSWORD to the password of the database user that the application"
                                + " logs in with. .env.example says how to make this user")
        String applicationPassword) {}
