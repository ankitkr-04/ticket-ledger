package com.ticketledger.service.payment;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.enums.WebhookResult;
import com.ticketledger.domain.event.AdminAlertEvent;
import com.ticketledger.domain.repository.WebhookEventRepository;
import com.ticketledger.dto.payment.DisputeWebhookRequest;
import com.ticketledger.dto.payment.IgnoredWebhookRequest;
import com.ticketledger.dto.payment.PaymentWebhookRequest;
import com.ticketledger.dto.payment.ProviderEvent;
import com.ticketledger.dto.payment.RefundWebhookRequest;
import com.ticketledger.dto.payment.UnreadableWebhookRequest;
import com.ticketledger.service.booking.BookingPaymentService;
import com.ticketledger.service.dispute.DisputeEventHandler;
import com.ticketledger.service.refund.RefundEventHandler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Does the work of a message from a payment provider once, however often the provider sends it. */
@Service
@RequiredArgsConstructor
@Slf4j
public class WebhookService {

    private final WebhookEventRepository webhookEventRepository;
    private final BookingPaymentService bookingPaymentService;
    private final RefundEventHandler refundEventHandler;
    private final DisputeEventHandler disputeEventHandler;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * One transaction, so that a stored event is always done. If the work fails, the event is not stored either, and
     * the provider's repeat starts anew.
     */
    @Transactional
    public void receive(ProviderEvent event) {
        int inserted = webhookEventRepository.insertIfAbsent(
                event.provider().name(),
                event.eventId(),
                event.type(),
                event.request().reference(),
                event.occurredAt());
        if (inserted == 0) {
            log.info("Event {} was done before", event.eventId());
            return;
        }
        webhookEventRepository.saveResult(event.provider(), event.eventId(), work(event));
    }

    private WebhookResult work(ProviderEvent event) {
        return switch (event.request()) {
            case PaymentWebhookRequest payment -> bookingPaymentService.processPaymentWebhook(payment);
            case RefundWebhookRequest(var refund) -> refundEventHandler.handle(event.provider(), refund);
            case DisputeWebhookRequest(var dispute) ->
                disputeEventHandler.handle(event.provider(), event.occurredAt(), dispute);
            case IgnoredWebhookRequest(var reference) -> {
                log.info("Event {} ({}) about {} is ignored", event.eventId(), event.type(), reference);
                yield WebhookResult.IGNORED;
            }
            case UnreadableWebhookRequest(var hint) -> {
                eventPublisher.publishEvent(new AdminAlertEvent(
                        null,
                        "A message from a payment provider cannot be read",
                        "Look up the event %s (%s) at %s. %s"
                                .formatted(event.eventId(), event.type(), event.provider(), hint)));
                yield WebhookResult.NEEDS_PERSON;
            }
        };
    }
}
