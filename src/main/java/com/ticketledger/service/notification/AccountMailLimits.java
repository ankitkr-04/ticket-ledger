package com.ticketledger.service.notification;

import java.sql.Timestamp;
import java.time.Instant;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.LoginProperties;
import com.ticketledger.config.properties.LoginProperties.Allowance;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.MailKind;
import com.ticketledger.domain.enums.UserRole;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.util.CryptoUtil;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Who is logged in can log in again and again, and each time a mail goes out. Without a limit one account could use up
 * the mails of a day for everybody.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AccountMailLimits {

    private final JdbcClient jdbc;
    private final LoginProperties properties;

    /** Like {@link #allow}, for a mail that the user waits for. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void require(User user, MailKind kind) {
        if (!allow(user, kind)) {
            throw new ApplicationException(ErrorCode.TOO_MANY_ATTEMPTS);
        }
    }

    /** Counts this mail. Joins the transaction, so what is undone does not count. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean allow(User user, MailKind kind) {
        Allowance rule = user.getRole() == UserRole.CUSTOMER
                ? properties.accountMails().customer()
                : properties.accountMails().privileged();
        Instant now = Instant.now();
        int count = jdbc.sql("""
                        INSERT INTO login_attempts AS a (kind, key_hash, attempts, window_started_at)
                        VALUES ('ACCOUNT_MAIL', :key, 1, :now)
                        ON CONFLICT (kind, key_hash) DO UPDATE SET
                            attempts = CASE WHEN a.window_started_at <= :over THEN 1 ELSE a.attempts + 1 END,
                            window_started_at = CASE WHEN a.window_started_at <= :over THEN :now
                                ELSE a.window_started_at END,
                            updated_at = now()
                        RETURNING attempts
                        """)
                .param("key", CryptoUtil.sha256(user.getId() + "\n" + kind))
                .param("now", Timestamp.from(now))
                .param("over", Timestamp.from(now.minus(rule.window())))
                .query(Integer.class)
                .single();
        if (count == rule.count() + 1) {
            log.warn(
                    "User {} gets no more mails of the kind {} for now: {} within {} are the limit",
                    user.getId(),
                    kind,
                    rule.count(),
                    rule.window());
        }
        return count <= rule.count();
    }
}
