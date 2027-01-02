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

import com.ticketledger.config.properties.MailDeliveryProperties;
import com.ticketledger.config.properties.MailDeliveryProperties.Delivery;
import com.ticketledger.domain.enums.CodePurpose;
import com.ticketledger.domain.enums.MailKind;
import com.ticketledger.domain.repository.MailRepository;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.login.LoginLimits;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * The mail service takes only so many mails a day. Everybody can ask for a code, so codes may not use up the mails that
 * warn us or the owner of an account. A long queue of other mails must not stop all codes either, so a part of the day
 * is kept for them.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class MailBudget {

    /** Any number that nothing else in this database locks. */
    private static final long LOCK_ID = 7_345_001;

    /** A second one: whoever sends an invitation also waits for its row, and must not hold up requests for codes. */
    private static final long SENDING_LOCK_ID = 7_345_002;

    private final MailDeliveryProperties properties;
    private final MailRepository mailRepository;
    private final JdbcClient jdbc;
    private final LoginLimits loginLimits;

    private final Map<CodePurpose, LocalDate> lastAlerts = new ConcurrentHashMap<>();

    /**
     * Call it in the transaction that adds the mail, before anything else. Whoever asks at the same moment waits until
     * that mail can be counted.
     *
     * @param address of whoever asks. While only the room for codes is left, one address gets only a few of them.
     * @throws ApplicationException before anybody has looked whether the email has an account
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireRoomFor(CodePurpose purpose, String address) {
        if (properties.delivery() != Delivery.REAL) {
            return;
        }
        jdbc.sql("SELECT pg_advisory_xact_lock(:id)").param("id", LOCK_ID).query(row -> {});

        Instant now = Instant.now();
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        Instant startOfDay = today.atStartOfDay(ZoneOffset.UTC).toInstant();
        long mails = mailRepository.countForToday(startOfDay, MailOutbox.ANSWERS_TO_A_REQUEST);
        if (mails < limitFor(purpose)) {
            return;
        }
        long codes = mailRepository.countCodes(startOfDay, MailOutbox.ANSWERS_TO_A_REQUEST);
        if (codes < reservedFor(purpose)) {
            loginLimits.countCodeFromReserve(address);
            return;
        }
        if (!today.equals(lastAlerts.put(purpose, today))) {
            log.error(
                    "Nobody gets a code by mail for {} before 00:00 UTC: {} mails count for today, {} of them codes, and"
                            + " the others are kept for what matters more",
                    purpose,
                    mails,
                    codes);
        }
        throw new ApplicationException(ErrorCode.NO_MORE_MAILS_TODAY, Duration.between(now, startOfNextDay(now)));
    }

    /**
     * Call it in the transaction that reserves the mail. Whoever sends at the same moment waits until it is reserved,
     * because a cancelled show brings hundreds of mails at once.
     *
     * @return false if this mail would take the room that is kept for codes
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean maySendNow(MailKind kind, Instant now) {
        if (properties.delivery() != Delivery.REAL || MailOutbox.BEFORE_OTHERS.contains(kind)) {
            return true;
        }
        jdbc.sql("SELECT pg_advisory_xact_lock(:id)")
                .param("id", SENDING_LOCK_ID)
                .query(row -> {});

        Instant startOfDay = LocalDate.ofInstant(now, ZoneOffset.UTC)
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant();
        long codes = mailRepository.countCodes(startOfDay, MailOutbox.ANSWERS_TO_A_REQUEST);
        long others = mailRepository.countTakenOrOnTheWay(startOfDay, now, MailOutbox.ANSWERS_TO_A_REQUEST);
        return others + Math.max(codes, properties.reservedForCodes()) < properties.dailyLimit();
    }

    /** The mail service counts anew from then on. */
    static Instant startOfNextDay(Instant now) {
        return LocalDate.ofInstant(now, ZoneOffset.UTC)
                .plusDays(1)
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant();
    }

    private int reservedFor(CodePurpose purpose) {
        return isForNewPeople(purpose) ? properties.reservedForNewPeople() : properties.reservedForCodes();
    }

    /** Strangers can cause mails to new people. They must not use up what people with an account need. */
    private int limitFor(CodePurpose purpose) {
        return isForNewPeople(purpose) ? properties.dailyLimitForNewPeople() : properties.dailyLimitForCodes();
    }

    private static boolean isForNewPeople(CodePurpose purpose) {
        return switch (purpose) {
            case REGISTRATION, GOOGLE_LOGIN -> true;
            case PASSWORD_RESET, AUTHENTICATOR_SETUP, EMAIL_CHANGE, ACCOUNT_PROOF -> false;
        };
    }
}
