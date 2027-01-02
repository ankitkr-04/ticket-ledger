package com.ticketledger.service.google;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.util.UUID;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import com.ticketledger.config.properties.GoogleProperties;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.context.Client;

/** Without a client ID. Everything else is in GoogleLoginIntegrationTest. */
class GoogleLoginsTest {

    @Test
    void withoutAClientIdTheApplicationStartsAndAllPathsSayThatThereIsNoGoogle() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Settings.class)
                .withPropertyValues("GOOGLE_CLIENT_ID=")
                .run(context -> {
                    var properties = context.getBean(GoogleProperties.class);
                    assertThat(new GoogleTokens(properties).read("a.b.c")).isEmpty();
                    var client = new Client("127.0.0.1", null);
                    var logins = new GoogleLogins(
                            properties,
                            mock(),
                            mock(),
                            mock(),
                            mock(),
                            mock(),
                            mock(),
                            mock(),
                            mock(),
                            mock(),
                            mock(),
                            mock(),
                            mock());

                    assertNotAvailable(() -> logins.begin(client));
                    assertNotAvailable(() -> logins.login("token", client));
                    assertNotAvailable(() -> logins.confirm(UUID.randomUUID(), "12345678", client));
                });
    }

    private static void assertNotAvailable(ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        ApplicationException.class,
                        refusal -> assertThat(refusal.getErrorCode()).isEqualTo(ErrorCode.GOOGLE_LOGIN_NOT_AVAILABLE));
    }

    @Configuration
    @EnableConfigurationProperties(GoogleProperties.class)
    static class Settings {}
}
