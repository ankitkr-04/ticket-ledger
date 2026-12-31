package com.ticketledger.service.scheduler;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.ticketledger.service.booking.BookingCompletionService;

import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

@Component
@RequiredArgsConstructor
public class BookingCompletionScheduler {

    private final BookingCompletionService bookingCompletionService;

    @Scheduled(fixedDelayString = "${ticketledger.booking.completion.interval}")
    @SchedulerLock(
            name = "BookingCompletionScheduler_completeTickets",
            lockAtLeastFor = "${ticketledger.booking.completion.lock-at-least-for}",
            lockAtMostFor = "${ticketledger.booking.completion.lock-at-most-for}")
    public void completeTickets() {
        bookingCompletionService.completeTickets();
    }
}
