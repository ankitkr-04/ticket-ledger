package com.ticketledger.support;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.cfg.JdbcSettings;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** What Hibernate sends to the database. A batch counts once. Our jobs run at the same time and are left out. */
@TestConfiguration(proxyBeanMethods = false)
public class SqlOfThisThread {

    private static final ThreadLocal<List<String>> STATEMENTS = new ThreadLocal<>();

    @Bean
    HibernatePropertiesCustomizer statementsOfTests() {
        StatementInspector inspector = sql -> {
            String sent = LockSwitch.change(sql);
            List<String> statements = STATEMENTS.get();
            if (statements != null) {
                statements.add(sent);
            }
            return sent;
        };
        return properties -> properties.put(JdbcSettings.STATEMENT_INSPECTOR, inspector);
    }

    public static List<String> during(Runnable work) {
        List<String> statements = new ArrayList<>();
        STATEMENTS.set(statements);
        try {
            work.run();
        } finally {
            STATEMENTS.remove();
        }
        return statements;
    }
}
