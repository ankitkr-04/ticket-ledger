package com.ticketledger.config.database;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.ticketledger.config.properties.DatabaseProperties;

import lombok.RequiredArgsConstructor;

/**
 * Asks the database who the application is there, before the first request or job. A user inside {@code DB_URL} beats
 * the one from our settings, and {@link ApplicationRights} has checked only that one.
 */
@Component
@RequiredArgsConstructor
public class ApplicationLogin implements SmartInitializingSingleton {

    private final JdbcTemplate jdbc;
    private final DatabaseProperties properties;

    @Override
    public void afterSingletonsInstantiated() {
        String user = jdbc.queryForObject("SELECT current_user", String.class);
        if (!properties.applicationUser().equals(user)) {
            throw new IllegalStateException("The application is logged in to the database as " + user + " and not as "
                    + properties.applicationUser() + ". Take the user and the password out of DB_URL."
                    + " They belong into DB_APP_USER and DB_APP_PASSWORD");
        }
    }
}
