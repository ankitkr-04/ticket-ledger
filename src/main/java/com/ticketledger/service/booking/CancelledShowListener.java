package com.ticketledger.service.booking;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.ticketledger.domain.event.ShowtimeCancelledEvent;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class CancelledShowListener {

    private final CancelledShowService cancelledShowService;

    /** Only saves the customers a minute: if this is lost, the job finds their bookings. */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void endBookings(ShowtimeCancelledEvent event) {
        cancelledShowService.endWaitingBookings();
    }
}
