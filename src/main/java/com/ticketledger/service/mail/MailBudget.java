package com.ticketledger.service.mail;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.MailDeliveryProperties;
import com.ticketledger.config.MailDeliveryProperties.Delivery;
import com.ticketledger.domain.enums.CodePurpose;
import com.ticketledger.domain.repository.MailRepository;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * The mail service takes only so many mails a day. Everybody can ask for a code, so codes may not use up the mails that
 * warn us or the owner of an account.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class MailBudget {

    /** Any number that nothing else in this database locks. */
    private static final long LOCK_ID = 7_345_001;

    private final MailDeliveryProperties properties;
    private final MailRepository mailRepository;
    private final JdbcClient jdbc;

    private final Map<CodePurpose, LocalDate> lastAlerts = new ConcurrentHashMap<>();

    /**
     * Call it in the transaction that adds the mail, before anything else. Whoever asks at the same moment waits until
     * that mail can be counted.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireRoomFor(CodePurpose purpose) {
        if (properties.delivery() != Delivery.REAL) {
            return;
        }
        jdbc.sql("SELECT pg_advisory_xact_lock(:id)").param("id", LOCK_ID).query(row -> {});

        Instant now = Instant.now();
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        Instant startOfDay = today.atStartOfDay(ZoneOffset.UTC).toInstant();
        int limit = limitFor(purpose);
        if (mailRepository.countForToday(startOfDay, MailOutbox.ANSWERS_TO_A_REQUEST) < limit) {
            return;
        }
        if (!today.equals(lastAlerts.put(purpose, today))) {
            log.error(
                    "Nobody gets a code by mail for {} before 00:00 UTC: {} mails count for today, and the others are"
                            + " kept for what matters more",
                    purpose,
                    limit);
        }
        Instant tomorrow = today.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        throw new ApplicationException(ErrorCode.NO_MORE_MAILS_TODAY, Duration.between(now, tomorrow));
    }

    /** Strangers can cause mails to new people. They must not use up what people with an account need. */
    private int limitFor(CodePurpose purpose) {
        return switch (purpose) {
            case REGISTRATION, GOOGLE_LOGIN -> properties.dailyLimitForNewPeople();
            case PASSWORD_RESET, AUTHENTICATOR_SETUP, EMAIL_CHANGE, ACCOUNT_PROOF -> properties.dailyLimitForCodes();
        };
    }
}
