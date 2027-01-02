package com.ticketledger.service.mail;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.MailDeliveryProperties;
import com.ticketledger.domain.entity.Mail;
import com.ticketledger.domain.enums.MailKind;
import com.ticketledger.domain.enums.MailStatus;
import com.ticketledger.domain.event.MailWaitingEvent;
import com.ticketledger.domain.repository.MailRepository;
import com.ticketledger.service.mail.DeliveryResult.AddressRefused;
import com.ticketledger.service.mail.DeliveryResult.Failed;
import com.ticketledger.service.mail.DeliveryResult.NoServer;
import com.ticketledger.service.mail.DeliveryResult.Sent;
import com.ticketledger.service.mail.DeliveryResult.Skipped;
import com.ticketledger.util.Texts;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Keeps the mails in the table. Nothing here talks to the mail server, because every method runs in a transaction. */
@Service
@RequiredArgsConstructor
@Slf4j
public class MailOutbox {

    private static final int LONGEST_SUBJECT = 200;
    private static final int MOST_DOUBLINGS = 20;
    private static final double SPREAD = 0.2;

    /** Somebody sits in front of the page and waits for these. */
    static final Set<MailKind> ANSWERS_TO_A_REQUEST = EnumSet.of(
            MailKind.REGISTRATION_CODE,
            MailKind.ACCOUNT_EXISTS,
            MailKind.PASSWORD_RESET_CODE,
            MailKind.AUTHENTICATOR_CODE,
            MailKind.GOOGLE_LOGIN_CODE,
            MailKind.ACCOUNT_PROOF_CODE,
            MailKind.EMAIL_CHANGE_CODE);

    /** Go out first, and also when the day has only room for codes left. */
    public static final Set<MailKind> BEFORE_OTHERS = EnumSet.copyOf(ANSWERS_TO_A_REQUEST);

    /** They go to people who may have no account. */
    private static final Set<MailKind> ABOUT_A_CODE = EnumSet.copyOf(ANSWERS_TO_A_REQUEST);

    static {
        BEFORE_OTHERS.add(MailKind.ADMIN_ALERT);
        ABOUT_A_CODE.add(MailKind.ADMIN_INVITATION);
    }

    private final MailRepository mailRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final MailDeliveryProperties properties;
    private final SecretTexts secretTexts;
    private final MailBudget budget;

    /**
     * A mail that the caller may send alone for a while.
     *
     * @param sendingId the same at each try as long as the text is the same
     */
    public record Claim(UUID mailId, String sendingId, String recipient, String subject, String body) {

        /** Without the text, because it can hold a code. */
        @Override
        public String toString() {
            return "Claim[mailId=" + mailId + "]";
        }
    }

    /**
     * Joins the transaction of the change that the mail tells about. That can be a payment, so no text may make this
     * fail.
     */
    @Transactional
    public void add(MailKind kind, String recipient, String subject, String body) {
        save(kind, recipient, subject, withoutNul(body), null);
    }

    /**
     * For a text with a code in it, which is written by {@link SecretTexts} when the mail goes out and is never saved.
     *
     * @param secretId what the code belongs to
     */
    @Transactional
    public void addWithSecret(MailKind kind, String recipient, String subject, UUID secretId) {
        save(kind, recipient, subject, null, secretId);
    }

    private void save(MailKind kind, String recipient, String subject, @Nullable String body, @Nullable UUID secretId) {
        Mail mail = new Mail();
        mail.setKind(kind);
        mail.setRecipient(withoutNul(recipient));
        mail.setSubject(oneShortLine(subject));
        mail.setBody(body);
        mail.setSecretId(secretId);
        mail.setNextAttemptAt(Instant.now());
        mailRepository.save(mail);
        eventPublisher.publishEvent(new MailWaitingEvent(mail.getId()));
    }

    /**
     * Locks the mail and then the row of its code. Everybody else locks codes first, but only adds mails and never waits
     * for one, so nobody waits in a circle.
     *
     * @return empty if somebody else has it, or it is not due, already finished, no longer wanted or has to wait for the
     *     next day
     */
    @Transactional
    public Optional<Claim> claim(UUID mailId) {
        Instant now = Instant.now();
        return mailRepository.lockIfDue(mailId, now).flatMap(mail -> {
            if (!budget.maySendNow(mail.getKind(), now)) {
                waitForNextDay(mail, now);
                return Optional.empty();
            }
            UUID secretId = mail.getSecretId();
            Optional<String> text =
                    secretId == null ? Optional.ofNullable(mail.getBody()) : textWithSecret(mail, secretId);
            if (text.isEmpty()) {
                mail.setStatus(MailStatus.SKIPPED);
                mail.setLastError("Nobody may get this code, or it is no longer needed");
                return Optional.empty();
            }
            mail.setAttempts(mail.getAttempts() + 1);
            mail.setFirstAttemptAt(Objects.requireNonNullElse(mail.getFirstAttemptAt(), now));
            mail.setNextAttemptAt(now.plus(properties.lease()));
            mail.setLastError(null); // Without an error it counts as on the way, see countTakenOrOnTheWay.
            String sendingId = secretId == null ? mail.getId().toString() : mail.getId() + "-" + mail.getAttempts();
            return Optional.of(new Claim(mail.getId(), sendingId, mail.getRecipient(), mail.getSubject(), text.get()));
        });
    }

    /** The time for trying is moved too: a mail is not given up because it had to wait here. */
    private static void waitForNextDay(Mail mail, Instant now) {
        Instant nextDay = MailBudget.startOfNextDay(now);
        Instant firstAttempt = mail.getFirstAttemptAt();
        if (firstAttempt != null) {
            mail.setFirstAttemptAt(firstAttempt.plus(Duration.between(now, nextDay)));
        }
        mail.setNextAttemptAt(nextDay);
        mail.setLastError("Waits until 00:00 UTC, because the rest of the day is kept for codes");
        log.warn(
                "Mail {} ({}) waits until 00:00 UTC: the rest of the day is kept for codes",
                mail.getId(),
                mail.getKind());
    }

    /** Only the newest mail gets a code. Two that go out together would end each other's code. */
    private Optional<String> textWithSecret(Mail mail, UUID secretId) {
        return mailRepository.existsBySecretIdAndCreatedAtAfter(secretId, mail.getCreatedAt())
                ? Optional.empty()
                : secretTexts.write(mail.getKind(), secretId);
    }

    /**
     * Safe to call late: a mail that somebody else has finished meanwhile stays as it is.
     *
     * @return the status that it has now, or empty if nothing was changed
     */
    @Transactional
    public Optional<MailStatus> record(UUID mailId, DeliveryResult result) {
        Mail mail = mailRepository
                .findByIdWithLock(mailId)
                .filter(found -> found.getStatus() == MailStatus.WAITING)
                .orElse(null);
        if (mail == null) {
            return Optional.empty();
        }
        switch (result) {
            case Sent() -> {
                mail.setStatus(MailStatus.SENT);
                mail.setSentAt(Instant.now());
                mail.setLastError(null);
            }
            case Skipped(String reason) -> {
                mail.setStatus(MailStatus.SKIPPED);
                mail.setLastError(reason);
            }
            case AddressRefused(String reason) -> giveUp(mail, reason);
            case Failed(String reason) -> repeatLater(mail, reason);
            case NoServer(String reason) -> repeatLater(mail, reason);
        }
        return Optional.of(mail.getStatus());
    }

    @Transactional
    public int deleteOld() {
        Instant now = Instant.now();
        return mailRepository.deleteFinishedOfKinds(
                        ABOUT_A_CODE, now.minus(properties.cleanup().keepCodes()))
                + mailRepository.deleteFinished(
                        List.of(MailStatus.SENT, MailStatus.SKIPPED),
                        now.minus(properties.cleanup().keepSent()))
                + mailRepository.deleteFinished(
                        List.of(MailStatus.GAVE_UP),
                        now.minus(properties.cleanup().keepGivenUp()));
    }

    private void repeatLater(Mail mail, String reason) {
        Instant now = Instant.now();
        Instant firstAttempt = Objects.requireNonNullElse(mail.getFirstAttemptAt(), mail.getCreatedAt());
        Duration tryFor =
                ANSWERS_TO_A_REQUEST.contains(mail.getKind()) ? properties.tryCodesFor() : properties.tryFor();
        if (now.isBefore(firstAttempt.plus(tryFor))) {
            mail.setLastError(reason);
            mail.setNextAttemptAt(now.plus(pauseAfter(mail.getAttempts())));
        } else {
            giveUp(mail, reason);
        }
    }

    private static void giveUp(Mail mail, String reason) {
        mail.setStatus(MailStatus.GAVE_UP);
        mail.setLastError(reason);
        log.error("Mail {} ({}) was given up: {}", mail.getId(), mail.getKind(), reason);
    }

    /** With some chance in it, so that mails which failed together do not all come back together. */
    private Duration pauseAfter(int attempts) {
        long doublings = 1L << Math.clamp(attempts - 1L, 0, MOST_DOUBLINGS);
        Duration pause = properties.firstPause().multipliedBy(doublings);
        Duration capped = pause.compareTo(properties.longestPause()) > 0 ? properties.longestPause() : pause;
        long spread =
                (long) (capped.toMillis() * SPREAD * ThreadLocalRandom.current().nextDouble());
        return capped.plusMillis(spread);
    }

    /** A line break in a subject could add a header of its own to the mail. */
    private static String oneShortLine(String subject) {
        String line = Texts.oneLine(subject);
        return line.codePointCount(0, line.length()) <= LONGEST_SUBJECT
                ? line
                : line.substring(0, line.offsetByCodePoints(0, LONGEST_SUBJECT - 1)) + "…";
    }

    /** PostgreSQL refuses this one character in every text. */
    private static String withoutNul(String text) {
        return text.replace("\0", "");
    }
}
