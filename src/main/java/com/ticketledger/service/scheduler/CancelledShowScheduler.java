package com.ticketledger.service.scheduler;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.ticketledger.service.booking.CancelledShowService;

import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

/** Ends bookings of cancelled shows that were too many for one run, that failed, or whose server stopped. */
@Component
@RequiredArgsConstructor
public class CancelledShowScheduler {

    private final CancelledShowService cancelledShowService;

    @Scheduled(fixedDelayString = "${ticketledger.cinema.cancel-show.interval}")
    @SchedulerLock(
            name = "CancelledShowScheduler_endWaitingBookings",
            lockAtLeastFor = "${ticketledger.cinema.cancel-show.lock-at-least-for}",
            lockAtMostFor = "${ticketledger.cinema.cancel-show.lock-at-most-for}")
    public void endWaitingBookings() {
        cancelledShowService.endWaitingBookings();
    }
}
