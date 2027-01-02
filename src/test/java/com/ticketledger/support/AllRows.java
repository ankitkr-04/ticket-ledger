package com.ticketledger.support;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;

/** The whole database as text, to see that a request has changed nothing. */
public final class AllRows {

    private AllRows() {}

    /** @param except tables that may change */
    public static Map<String, String> of(JdbcTemplate jdbc, Set<String> except) {
        return jdbc.queryForList("""
                        SELECT table_name FROM information_schema.tables
                        WHERE table_schema = 'public' AND table_type = 'BASE TABLE' AND table_name <> 'shedlock'
                        """, String.class).stream()
                .filter(table -> !except.contains(table))
                .collect(Collectors.toMap(
                        table -> table,
                        table -> String.valueOf(jdbc.queryForObject(
                                "SELECT string_agg(t::text, '\n' ORDER BY t::text) FROM " + table + " t",
                                String.class))));
    }
}
