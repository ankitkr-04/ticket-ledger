package com.ticketledger.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.SqlConfig;
import org.springframework.test.context.jdbc.SqlMergeMode;

import com.ticketledger.service.gateway.PaymentGateway;

/**
 * Runs the whole application on a random port against a real PostgreSQL and empties the database after each
 * test. Stripe is a mock, which a test can inject as {@link PaymentGateway}. Mails go to {@link MailServer}.
 *
 * <p>All test classes share one application and one database. A class that adds its own mock or property
 * starts another one, which costs far more time than the tests themselves.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import({
    PostgresTestConfiguration.class,
    SqlOfThisThread.class,
    PaidBookings.class,
    RefundSteps.class,
    Logins.class,
    MailCodes.class,
    LeakedPasswordsStandIn.class,
    GoogleStandIn.class,
    MailServer.class
})
@ActiveProfiles("test")
@MockitoBean(types = PaymentGateway.class)
@Sql(
        scripts = "/sql/clean_test_data.sql",
        config = @SqlConfig(dataSource = DatabaseOwner.DATA_SOURCE, transactionManager = DatabaseOwner.TRANSACTIONS),
        executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
@SqlMergeMode(SqlMergeMode.MergeMode.MERGE)
public @interface IntegrationTest {}
