package com.ticketledger.support;

import java.util.Map;

import javax.sql.DataSource;

import org.springframework.boot.flyway.autoconfigure.FlywayConnectionDetails;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import com.ticketledger.config.properties.DatabaseProperties;

/**
 * Starts a throw-away PostgreSQL for the tests, never the development database. Like there, the application logs in as
 * a user with few rights, whom the same script has made. Only Flyway and {@link DatabaseOwner} use the strong one.
 */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresTestConfiguration {

    private static final String SCRIPT = "application-user.sh";

    @Bean
    @ServiceConnection(type = FlywayConnectionDetails.class)
    PostgreSQLContainer postgres(DatabaseProperties application) {
        // In memory, because it starts faster and nothing here outlives the tests.
        return new PostgreSQLContainer(ComposeImages.imageOf("postgres"))
                .withTmpFs(Map.of("/var/lib/postgresql", "rw"))
                .withEnv("DB_APP_USER", application.applicationUser())
                .withEnv("DB_APP_PASSWORD", application.applicationPassword())
                .withCopyFileToContainer(
                        MountableFile.forHostPath("docker/" + SCRIPT, 0755), "/docker-entrypoint-initdb.d/" + SCRIPT);
    }

    @Bean
    JdbcConnectionDetails loginOfTheApplication(PostgreSQLContainer postgres, DatabaseProperties application) {
        return new JdbcConnectionDetails() {
            @Override
            public String getJdbcUrl() {
                return postgres.getJdbcUrl();
            }

            @Override
            public String getUsername() {
                return application.applicationUser();
            }

            @Override
            public String getPassword() {
                return application.applicationPassword();
            }
        };
    }

    @Bean
    DatabaseOwner databaseOwner(PostgreSQLContainer postgres) {
        return new DatabaseOwner(postgres);
    }

    // The next two are for the script that empties the database. It finds them by name, and nobody else gets them.

    @Bean(name = DatabaseOwner.DATA_SOURCE, autowireCandidate = false)
    DataSource ownerDataSource(DatabaseOwner owner) {
        return owner.dataSource();
    }

    @Bean(name = DatabaseOwner.TRANSACTIONS, autowireCandidate = false)
    PlatformTransactionManager ownerTransactions(DatabaseOwner owner) {
        return owner.transactionManager();
    }
}
