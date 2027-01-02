package com.ticketledger.service.login;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.config.properties.LeakedPasswordsAtLoginProperties;
import com.ticketledger.domain.enums.SecurityEventKind;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.service.context.LogId;
import com.ticketledger.service.login.LeakedPasswords.Finding;
import com.ticketledger.service.notification.AccountMails;
import com.ticketledger.service.rights.SecurityEvents;

import lombok.extern.slf4j.Slf4j;

/**
 * Tells people that their password has leaked since they chose it. Only a login knows the password, so this is the only
 * moment to look. It happens in the background: a login neither waits for it nor fails because of it.
 *
 * <p>The password stays in the memory of that one task. So this is no {@code @Async} method: if one fails, all its
 * parameters go into the log.
 */
@Service
@Slf4j
public class LeakedPasswordsAtLogin {

    private final LeakedPasswords leakedPasswords;
    private final LeakedPasswordsAtLoginProperties properties;
    private final UserRepository userRepository;
    private final SecurityEvents securityEvents;
    private final AccountMails accountMails;
    private final TransactionTemplate transactionTemplate;
    private final SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("leaked-password-");

    public LeakedPasswordsAtLogin(
            LeakedPasswords leakedPasswords,
            LeakedPasswordsAtLoginProperties properties,
            UserRepository userRepository,
            SecurityEvents securityEvents,
            AccountMails accountMails,
            TransactionTemplate transactionTemplate) {
        this.leakedPasswords = leakedPasswords;
        this.properties = properties;
        this.userRepository = userRepository;
        this.securityEvents = securityEvents;
        this.accountMails = accountMails;
        this.transactionTemplate = transactionTemplate;
        executor.setVirtualThreads(true);
        executor.setConcurrencyLimit(properties.parallel());
        executor.setRejectTasksWhenLimitReached(true);
        executor.setTaskDecorator(LogId::keep);
    }

    /** @param hash the one that the password was right for */
    public void look(UUID userId, String hash, String password) {
        if (!properties.enabled() || !leakedPasswords.isEnabled()) {
            return;
        }
        try {
            executor.execute(() -> lookNow(userId, hash, password));
        } catch (TaskRejectedException e) {
            log.warn("Too many passwords are looked up right now, so one waits for the next login");
        }
    }

    private void lookNow(UUID userId, String hash, String password) {
        try {
            // The database keeps microseconds, and the value is compared later.
            Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
            if (!isDue(userId, hash, now)) {
                return;
            }
            Finding finding = leakedPasswords.look(password);
            if (finding == Finding.UNKNOWN) {
                transactionTemplate.executeWithoutResult(status -> userRepository.forgetPasswordCheck(userId, now));
            } else if (finding == Finding.LEAKED) {
                transactionTemplate.executeWithoutResult(status -> remember(userId, hash, now));
            }
        } catch (RuntimeException e) {
            // Only the kind of failure, to be sure that nothing of the password is in it.
            log.warn(
                    "The password of user {} was not looked up: {}",
                    userId,
                    e.getClass().getSimpleName());
        }
    }

    /** Remembered before the look, so that of two logins at the same moment only one asks. */
    private boolean isDue(UUID userId, String hash, Instant now) {
        return Boolean.TRUE.equals(transactionTemplate.execute(
                status -> userRepository.beginPasswordCheck(userId, hash, now, now.minus(properties.every())) == 1));
    }

    private void remember(UUID userId, String hash, Instant now) {
        userRepository.lockAlsoIfDeleted(userId);
        userRepository
                .findById(userId)
                // Somebody may have chosen a new one meanwhile.
                .filter(user -> hash.equals(user.getPasswordHash()) && user.getPasswordLeakedAt() == null)
                .ifPresent(user -> {
                    user.setPasswordLeakedAt(now);
                    securityEvents.record(SecurityEventKind.PASSWORD_LEAKED, null, userId, null, null);
                    accountMails.writePasswordLeaked(user.getEmail());
                });
    }
}
