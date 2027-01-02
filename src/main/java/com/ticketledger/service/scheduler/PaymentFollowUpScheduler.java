package com.ticketledger.service.scheduler;

import java.time.Instant;
import java.util.List;

import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.ticketledger.config.properties.PaymentProperties;
import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.PaymentRepository.Unsettled;
import com.ticketledger.exception.NoFreeConnection;
import com.ticketledger.service.booking.BookingPaymentService;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.PaymentGateways;
import com.ticketledger.service.gateway.ProviderPayment;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

/**
 * Asks about payments whose hold is over, until they are paid or surely closed. It never gives up, because the money of
 * a customer could still come. Working on the same payment twice does no harm.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PaymentFollowUpScheduler {

    private final PaymentRepository paymentRepository;
    private final BookingPaymentService bookingPaymentService;
    private final PaymentGateways gateways;
    private final PaymentProperties properties;

    @Scheduled(fixedDelayString = "${ticketledger.payment.follow-up.interval}")
    @SchedulerLock(
            name = "PaymentFollowUpScheduler_settlePayments",
            lockAtLeastFor = "${ticketledger.payment.follow-up.lock-at-least-for}",
            lockAtMostFor = "${ticketledger.payment.follow-up.lock-at-most-for}")
    public void settlePayments() {
        PaymentProperties.FollowUp followUp = properties.followUp();
        List<Unsettled> due = paymentRepository.findUnsettled(Instant.now(), Limit.of(followUp.batchSize()));
        Instant stopAt = Instant.now().plus(followUp.timeBudget());
        int processed = 0;
        for (Unsettled payment : due) {
            if (!Instant.now().isBefore(stopAt)) {
                log.warn("The provider is slow: {} payments wait for the next run", due.size() - processed);
                break;
            }
            settle(payment);
            processed++;
        }
        if (processed > 0) {
            log.info("Asked about {} payments whose hold is over", processed);
        }
    }

    private void settle(Unsettled payment) {
        try {
            PaymentGateway gateway = gateways.of(payment.provider());
            String transactionId = payment.providerTransactionId();
            ProviderPayment answer = gateway.lookUp(transactionId);
            if (answer.state() != ProviderPaymentState.PAID && answer.state() != ProviderPaymentState.CLOSED) {
                answer = gateway.close(transactionId);
            }
            bookingPaymentService.recordAnswer(payment.paymentId(), transactionId, answer);
        } catch (RuntimeException e) {
            NoFreeConnection.rethrow(e);
            log.error("Payment {} stays open and is asked about again", payment.paymentId(), e);
            postpone(payment);
        }
    }

    /** Otherwise it would come first in every run, and many of them would keep the others from being asked about. */
    private void postpone(Unsettled payment) {
        try {
            bookingPaymentService.postponeQuestion(payment.paymentId());
        } catch (RuntimeException e) {
            log.error("Payment {} could not be postponed", payment.paymentId(), e);
        }
    }
}
