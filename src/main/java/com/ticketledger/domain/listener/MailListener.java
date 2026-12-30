package com.ticketledger.domain.listener;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.ticketledger.domain.event.MailWaitingEvent;
import com.ticketledger.service.mail.MailProcessor;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class MailListener {

    private final MailProcessor mailProcessor;

    /** Only saves the reader a minute: if this is lost, the job finds the mail in the table. */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void sendAtOnce(MailWaitingEvent event) {
        mailProcessor.process(event.mailId());
    }
}
