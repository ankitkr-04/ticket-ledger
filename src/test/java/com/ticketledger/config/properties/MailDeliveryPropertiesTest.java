package com.ticketledger.config.properties;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import com.ticketledger.config.properties.MailDeliveryProperties.Delivery;

/** Reads the real application.yaml with the names that stand in .env. */
class MailDeliveryPropertiesTest {

    private static final String[] MAIL_SERVICE = {
        "MAIL_HOST=smtp.mail-service.invalid",
        "MAIL_PORT=587",
        "MAIL_USERNAME=user",
        "MAIL_PASSWORD=never-print-this",
        "MAIL_FROM=Tickets <tickets@cinema.invalid>",
        "MAIL_SUPPORT=help@cinema.invalid"
    };

    private final ApplicationContextRunner start = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(Settings.class);

    @Test
    void mailsStayOnThisComputerAlsoIfTheMailServiceIsFilledIn() {
        start.withPropertyValues(MAIL_SERVICE).run(context -> {
            var mail = context.getBean(MailDeliveryProperties.class);
            assertThat(mail.delivery()).isEqualTo(Delivery.LOCAL);
            assertThat(mail.local().host()).isEqualTo("localhost");
            assertThat(mail.local().port()).isEqualTo(1025);
        });
    }

    /** On a server a forgotten MAIL_DELIVERY must not keep all mails without a word. */
    @Test
    void productionSendsRealMailsUnlessToldOtherwise() {
        start.withPropertyValues("spring.profiles.active=prod")
                .run(context -> assertThat(context)
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("MAIL_DELIVERY=real needs all of MAIL_HOST"));
        start.withPropertyValues(MAIL_SERVICE)
                .withPropertyValues("spring.profiles.active=prod")
                .run(context -> assertThat(
                                context.getBean(MailDeliveryProperties.class).delivery())
                        .isEqualTo(Delivery.REAL));
        start.withPropertyValues("spring.profiles.active=prod", "MAIL_DELIVERY=local")
                .run(context -> assertThat(
                                context.getBean(MailDeliveryProperties.class).delivery())
                        .isEqualTo(Delivery.LOCAL));
    }

    @ParameterizedTest
    @ValueSource(strings = {"daily-limit=80", "daily-limit-for-codes=100", "daily-limit-for-new-people=81"})
    void partsOfTheDayMustFitTogether(String wrong) {
        assertProblem("daily-limit-for-codes must be smaller than daily-limit", "ticketledger.mail." + wrong);
    }

    @ParameterizedTest
    @ValueSource(strings = {"reserved-for-codes=100", "reserved-for-new-people=21", "reserved-for-codes=9"})
    void roomForCodesMustFitIntoTheDay(String wrong) {
        assertProblem("reserved-for-codes must be smaller than daily-limit", "ticketledger.mail." + wrong);
    }

    @Test
    void codesMustNotBeKeptLongerThanOtherMails() {
        assertProblem("keep-codes must not be longer", "ticketledger.mail.cleanup.keep-codes=31d");
    }

    @Test
    void localNeedsNothingAndDoesNotEvenLookAtAWrongPort() {
        start.withPropertyValues("MAIL_PORT=not a number", "MAIL_FROM=", "MAIL_SUPPORT=")
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .getBean(MailDeliveryProperties.class)
                        .satisfies(mail -> assertThat(mail.from()).contains("@ticketledger.test"))
                        .satisfies(mail -> assertThat(mail.support()).contains("@ticketledger.test")));
    }

    @Test
    void realStartsWithAllValues() {
        start.withPropertyValues(MAIL_SERVICE)
                .withPropertyValues("MAIL_DELIVERY=real")
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .getBean(MailDeliveryProperties.class)
                        .satisfies(mail -> assertThat(mail.delivery()).isEqualTo(Delivery.REAL))
                        .satisfies(mail -> assertThat(mail.real().host()).isEqualTo("smtp.mail-service.invalid"))
                        .satisfies(mail -> assertThat(mail.support()).isEqualTo("help@cinema.invalid")));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"MAIL_HOST=", "MAIL_PORT=", "MAIL_USERNAME=", "MAIL_PASSWORD= ", "MAIL_FROM=", "MAIL_SUPPORT="})
    void realDoesNotStartWithoutOneOfThem(String missing) {
        assertProblem("MAIL_DELIVERY=real needs all of MAIL_HOST", missing, "MAIL_DELIVERY=real");
    }

    @ParameterizedTest
    @ValueSource(strings = {"MAIL_PORT=0", "MAIL_PORT=65536", "MAIL_PORT=smtp"})
    void realNeedsAPort(String wrong) {
        assertProblem("MAIL_PORT must be a number", wrong, "MAIL_DELIVERY=real");
    }

    @ParameterizedTest
    @ValueSource(strings = {"MAIL_FROM=cinema.invalid", "MAIL_SUPPORT=a@cinema.invalid, b@cinema.invalid"})
    void sendersMustBeAddresses(String wrong) {
        assertProblem("must each be one email address", wrong);
    }

    private void assertProblem(String message, String... values) {
        start.withPropertyValues(MAIL_SERVICE)
                .withPropertyValues(values)
                .run(context -> assertThat(context)
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining(message)
                        .hasMessageNotContaining("never-print-this"));
    }

    @Configuration
    @EnableConfigurationProperties(MailDeliveryProperties.class)
    static class Settings {}
}
