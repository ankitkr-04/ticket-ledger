package com.ticketledger.domain.listener;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.ticketledger.domain.event.AutomaticRefundEvent;
import com.ticketledger.service.refund.RefundProcessor;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class BookingRefundListener {

    private final RefundProcessor refundProcessor;

    /** Only saves the customer a minute: if this is lost, the job finds the refund in the table. */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void payBack(AutomaticRefundEvent event) {
        refundProcessor.process(event.refundId());
    }
}
