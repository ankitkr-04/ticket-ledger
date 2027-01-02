package com.ticketledger.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.config.properties.StripeProperties;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.ProviderRefund;
import com.ticketledger.service.gateway.RefundAnswer;
import com.ticketledger.service.gateway.RefundAnswer.Accepted;
import com.ticketledger.service.gateway.RefundAnswer.Refused;
import com.ticketledger.service.gateway.RefundAnswer.Unclear;
import com.ticketledger.service.gateway.RefundOrder;
import com.ticketledger.service.scheduler.RefundScheduler;
import com.ticketledger.support.PaidBookings.Ticket;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.JsonNode;

/** What an admin, Stripe and the clock do to a refund. */
@TestComponent
@RequiredArgsConstructor
public class RefundSteps {

    public static final String REASON = "The projector is broken";

    private final RestTestClient client;
    private final Logins logins;
    private final JdbcTemplate jdbc;
    private final PaymentGateway gateway;
    private final RefundScheduler scheduler;
    private final StripeProperties stripeProperties;

    public EntityExchangeResult<JsonNode> refund(Ticket ticket) {
        return refund(ticket, UUID.randomUUID().toString());
    }

    public EntityExchangeResult<JsonNode> refund(Ticket ticket, String key) {
        return refund(ticket, key, REASON, PaidBookings.ADMIN_EMAIL);
    }

    public EntityExchangeResult<JsonNode> refund(Ticket ticket, String key, String reason, String adminEmail) {
        return refund(ticket, key, reason, adminEmail, false);
    }

    /** The admin has read the warning that this refund is unusual. */
    public EntityExchangeResult<JsonNode> refundAllTheSame(Ticket ticket, String key) {
        return refund(ticket, key, REASON, PaidBookings.ADMIN_EMAIL, true);
    }

    /** The admin has also read that somebody has come in with a ticket of the booking. */
    public EntityExchangeResult<JsonNode> refundAlthoughSomebodyIsInside(Ticket ticket, String key) {
        return refund(
                ticket,
                key,
                PaidBookings.ADMIN_EMAIL,
                Map.of("reason", REASON, "understood", true, "understoodCheckIn", true));
    }

    private EntityExchangeResult<JsonNode> refund(
            Ticket ticket, String key, String reason, String adminEmail, boolean understood) {
        return refund(
                ticket,
                key,
                adminEmail,
                understood ? Map.of("reason", reason, "understood", true) : Map.of("reason", reason));
    }

    private EntityExchangeResult<JsonNode> refund(Ticket ticket, String key, String adminEmail, Map<String, ?> body) {
        return client.post()
                .uri("/api/v1/admin/bookings/{id}/refund", ticket.bookingId())
                .header("Authorization", "Bearer " + logins.tokenOf(adminEmail))
                .header("Idempotency-Key", key)
                .body(body)
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
    }

    /** Stripe says that the customer has paid. */
    public void pay(Ticket ticket) {
        send(StripeWebhooks.payload(StripeWebhooks.SUCCEEDED, ticket.paymentId(), ticket.transactionId()));
    }

    /** @param refundId null if the refund was made in the dashboard */
    public void report(Ticket ticket, String providerRefundId, UUID refundId, String status) {
        String type = "failed".equals(status) ? "refund.failed" : "refund.updated";
        send(StripeWebhooks.refundPayload(type, providerRefundId, refundId, ticket.transactionId(), status));
    }

    /** The customer disputes the whole payment. The status is spelled like at Stripe. */
    public void dispute(Ticket ticket, String status) {
        dispute(ticket, "dp_1", status, "25000 inr");
    }

    /** @param disputed in the smallest unit, such as "10000 inr" */
    public void dispute(Ticket ticket, String disputeId, String status, String disputed) {
        send(StripeWebhooks.disputePayload(
                        "charge.dispute.updated", disputeId, ticket.transactionId(), status, Instant.now(), null)
                .replace("25000", disputed.substring(0, disputed.indexOf(' ')))
                .replace("\"inr\"", "\"" + disputed.substring(disputed.indexOf(' ') + 1) + "\""));
    }

    public void send(String payload) {
        assertThat(statusFor(payload)).isEqualTo(200);
    }

    public int statusFor(String payload) {
        return client.post()
                .uri("/api/v1/webhooks/stripe")
                .header("Stripe-Signature", StripeWebhooks.signature(payload, stripeProperties.webhookSecret()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .exchange()
                .returnResult(Void.class)
                .getStatus()
                .value();
    }

    public void stripeAnswersARefundWith(ProviderRefundState status) {
        doAnswer(call -> accepted(call.getArgument(0), "re_1", status))
                .when(gateway)
                .refund(any());
    }

    public void stripeRefuses() {
        doReturn(new Refused("the charge is too old")).when(gateway).refund(any());
    }

    public void stripeIsUnclear() {
        doReturn(new Unclear("read timed out")).when(gateway).refund(any());
    }

    public void stripeListsNothing() {
        doReturn(Optional.empty()).when(gateway).findRefund(any());
    }

    public void stripeLists(ProviderRefundState status) {
        doAnswer(call -> Optional.of(accepted(call.getArgument(0), "re_1", status)))
                .when(gateway)
                .findRefund(any());
    }

    /** All refunds of any payment, for the look before a person settles. */
    public void stripeHas(ProviderRefund... refunds) {
        doReturn(Optional.of(List.of(refunds))).when(gateway).findAllRefunds(any());
    }

    /** @param refundId null if the refund was made in the dashboard */
    public static ProviderRefund providerRefund(String id, UUID refundId, ProviderRefundState status, String amount) {
        return new ProviderRefund(id, refundId, null, status, new BigDecimal(amount), null);
    }

    public static RefundAnswer accepted(RefundOrder order, String providerRefundId, ProviderRefundState status) {
        return new Accepted(new ProviderRefund(
                providerRefundId,
                order.refundId(),
                order.providerTransactionId(),
                status,
                new BigDecimal(PaidBookings.AMOUNT),
                null));
    }

    /** The pause before the next attempt is over. */
    public void runJobWhenDue() {
        jdbc.update("UPDATE refunds SET next_attempt_at = now() - interval '1 second'");
        scheduler.processDueRefunds();
    }

    /** All that has happened to this refund lies further back. */
    public void letHoursPass(Ticket ticket, int hours) {
        jdbc.update(
                "UPDATE refunds SET first_sent_at = first_sent_at - make_interval(hours => ?),"
                        + " created_at = created_at - make_interval(hours => ?) WHERE booking_id = ?",
                hours,
                hours,
                ticket.bookingId());
    }

    public UUID refundId(Ticket ticket) {
        return jdbc.queryForObject(
                "SELECT id FROM refunds WHERE booking_id = ? ORDER BY created_at DESC LIMIT 1",
                UUID.class,
                ticket.bookingId());
    }

    public String status(Ticket ticket) {
        return column(ticket, "status");
    }

    public String column(Ticket ticket, String column) {
        return jdbc.queryForObject(
                "SELECT (" + column + ")::text FROM refunds WHERE id = ?", String.class, refundId(ticket));
    }

    /** Action and status of each audit entry, oldest first. */
    public List<String> auditOf(Ticket ticket) {
        return jdbc.queryForList(
                "SELECT action || ' ' || status FROM admin_audit_log WHERE booking_id = ? ORDER BY created_at",
                String.class,
                ticket.bookingId());
    }
}
