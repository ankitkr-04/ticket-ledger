package com.ticketledger.service.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import com.ticketledger.config.properties.BookingProperties;
import com.ticketledger.domain.repository.IdempotencyKeyRepository;

/** Only what nobody can bring about with a real database: something between two statements. */
class IdempotencyServiceTest {

    private final IdempotencyKeyRepository repository = mock();

    @Test
    void requestWhoseOldKeyIsDeletedInBetweenIsTheFirstOne() {
        UUID key = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        when(repository.insertIfAbsent(eq(key), eq(user), eq("hash"), any())).thenReturn(0, 1);
        when(repository.findById(key)).thenReturn(Optional.empty());

        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Settings.class)
                .run(context -> assertThat(new IdempotencyService(repository, context.getBean(BookingProperties.class))
                                .lock(key, user, "hash"))
                        .isTrue());
    }

    @Configuration
    @EnableConfigurationProperties(BookingProperties.class)
    static class Settings {}
}
