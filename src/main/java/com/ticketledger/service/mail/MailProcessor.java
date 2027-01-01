package com.ticketledger.service.mail;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.ticketledger.exception.NoFreeConnection;
import com.ticketledger.service.mail.MailOutbox.Claim;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Makes one attempt to send a mail: reserve it, talk to the mail server, save the result. The mail server is asked
 * between two transactions, so no connection to the database waits for it. Never call this inside a transaction.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class MailProcessor {

    private final MailOutbox outbox;
    private final MailDelivery delivery;
    private final MailMetrics metrics;

    /**
     * Throws only if the pool has no connection left, so that a job stops. Whatever goes wrong, the mail stays in the
     * table and a job repeats it. If only the result cannot
     * be saved, it is sent a second time.
     *
     * @return empty if there was nothing to send, or the database did not answer
     */
    public Optional<DeliveryResult> process(UUID mailId) {
        try {
            Optional<Claim> claim = outbox.claim(mailId);
            if (claim.isEmpty()) {
                return Optional.empty();
            }
            DeliveryResult result = send(claim.get());
            outbox.record(mailId, result).ifPresent(metrics::countAttempt);
            return Optional.of(result);
        } catch (RuntimeException e) {
            NoFreeConnection.rethrow(e);
            log.error("Mail {} stays reserved until its lease ends", mailId, e);
            return Optional.empty();
        }
    }

    private DeliveryResult send(Claim mail) {
        try {
            return delivery.send(mail);
        } catch (RuntimeException e) {
            // Only the kind of failure: the message could name the recipient.
            String kind = e.getClass().getSimpleName();
            log.error("Mail {} could not be sent: {}", mail.mailId(), kind);
            return new DeliveryResult.Failed(kind);
        }
    }
}
