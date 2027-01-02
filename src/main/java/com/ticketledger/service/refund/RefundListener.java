package com.ticketledger.service.refund;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.ticketledger.domain.event.AutomaticRefundEvent;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class RefundListener {

    private final RefundProcessor refundProcessor;

    /** Only saves the customer a minute: if this is lost, the job finds the refund in the table. */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void payBack(AutomaticRefundEvent event) {
        refundProcessor.process(event.refundId());
    }
}
