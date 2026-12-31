package com.ticketledger.service.dispute;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.ticketledger.domain.entity.Dispute;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Refund;
import com.ticketledger.domain.enums.SettlementMethod;
import com.ticketledger.domain.event.AdminAlertEvent;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.util.Texts;

import lombok.RequiredArgsConstructor;

/**
 * What the owner reads about a dispute. Only the owner: it names IDs of the provider, and only the owner can answer
 * there. Never names the customer.
 */
@Component
@RequiredArgsConstructor
class DisputeAlerts {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern(
                    "d MMMM uuuu, HH:mm 'UTC'", Locale.ENGLISH)
            .withZone(ZoneOffset.UTC);

    private final RefundRepository refundRepository;
    private final BookingSeatRepository bookingSeatRepository;

    /** @param providerChargeId only needed if the payment is not known */
    AdminAlertEvent aboutNews(Dispute dispute, boolean isNew, @Nullable String providerChargeId) {
        String subject = switch (dispute.getStatus()) {
            case LOST -> "A dispute is lost: the customer keeps the money";
            case WON -> "A dispute is won: the money comes back to us";
            case PREVENTED, INQUIRY_CLOSED -> "A dispute has ended";
            case UNKNOWN -> "A dispute has a status that we do not know";
            default ->
                isNew ? "A customer disputes a payment at the bank" : "A dispute waits for your answer to the bank";
        };
        return alert(subject, dispute, providerChargeId);
    }

    AdminAlertEvent reminder(Dispute dispute) {
        return alert("Answer this dispute soon, or the money is lost", dispute, null);
    }

    private AdminAlertEvent alert(String subject, Dispute dispute, @Nullable String providerChargeId) {
        Payment payment = dispute.getPayment();
        return new AdminAlertEvent(null, subject, """
                Dispute at %s: %s over %s %s, %s
                Reason: %s
                Answer until: %s
                %s
                What to do: %s""".formatted(
                        dispute.getProvider(),
                        dispute.getProviderDisputeId(),
                        dispute.getAmount(),
                        dispute.getCurrency(),
                        inWords(dispute.getProviderStatus()),
                        inWords(dispute.getReason()),
                        dispute.getRespondBy() == null ? "not named" : TIME.format(dispute.getRespondBy()),
                        payment == null ? unknownPayment(providerChargeId) : about(payment, dispute),
                        whatToDo(dispute)));
    }

    private static String inWords(@Nullable String fromProvider) {
        return fromProvider == null ? "not named" : Texts.oneLine(fromProvider);
    }

    private static String unknownPayment(@Nullable String providerChargeId) {
        return "Payment: the provider has not named it. Charge there: %s. Find the booking by that before you pay anybody back."
                .formatted(Objects.requireNonNullElse(providerChargeId, "not named"));
    }

    private String about(Payment payment, Dispute dispute) {
        UUID bookingId = payment.getBooking().getId();
        return """
                Booking: %s
                Payment: %s, at the provider %s over %s %s%s
                Refund: %s
                Entry: %s""".formatted(
                        bookingId,
                        payment.getId(),
                        payment.getProviderTransactionId(),
                        payment.getAmount(),
                        payment.getCurrency(),
                        payment.getAttemptNumber() == Payment.OPENED_BY_US ? "" : ", a second charge for this booking",
                        refundOf(payment, dispute),
                        bookingSeatRepository.existsCheckedIn(bookingId)
                                ? "somebody has come in with a ticket of this booking. That is useful evidence."
                                : "nobody has come in with a ticket of this booking.");
    }

    private String refundOf(Payment payment, Dispute dispute) {
        String fromDashboard = payment.getAlertedRefunds().isEmpty()
                ? ""
                : " The provider has also reported: " + String.join(", ", payment.getAlertedRefunds()) + ".";
        return refundRepository
                        .findNotRefusedOfPayment(payment.getId())
                        .map(refund -> describe(refund, dispute))
                        .orElse("we have paid nothing back.")
                + fromDashboard;
    }

    private static String describe(Refund refund, Dispute dispute) {
        String money = refund.getAmount() + " " + refund.getCurrency();
        boolean mayPayTwice = dispute.getStatus().mayPayCustomer();
        return switch (refund.getStatus()) {
            case SUCCEEDED -> {
                Instant finishedAt = refund.getFinishedAt();
                String when = finishedAt == null ? "" : " on " + TIME.format(finishedAt);
                if (refund.getSettledHow() == SettlementMethod.DISPUTE) {
                    yield "%s, closed%s because of a dispute. We have not paid it.%s"
                            .formatted(
                                    money,
                                    when,
                                    mayPayTwice
                                            ? ""
                                            : " The customer has not got it through the bank now, so WE OWE IT AGAIN."
                                                    + " Pay it at the payment provider.");
                }
                yield (mayPayTwice ? "MONEY TWICE. " : "")
                        + "The customer has got %s back%s. Prove that to the bank.".formatted(money, when);
            }
            case OPEN, PENDING ->
                (mayPayTwice ? "MONEY TWICE, if it works and the dispute is lost. " : "")
                        + "One over %s is running.".formatted(money);
            case NEEDS_PERSON ->
                "one over %s waits for you. ".formatted(money)
                        + switch (dispute.getStatus()) {
                            case LOST ->
                                "Do not pay what the customer has got through the bank. Settle it with DISPUTE.";
                            case WON, INQUIRY_CLOSED -> "The customer has not got it through the bank, so it is owed.";
                            case PREVENTED -> "Find out first whether the customer has the money in another way.";
                            default -> "Do not pay it by hand while the dispute is open.";
                        };
            case REFUSED -> throw new IllegalStateException("The query leaves refused refunds out");
        };
    }

    private static String whatToDo(Dispute dispute) {
        return switch (dispute.getStatus()) {
            case INQUIRY_NEEDS_RESPONSE ->
                "The bank only asks so far, and no money has moved. Answer at the payment provider in time, or this can"
                        + " become a real dispute.";
            case NEEDS_RESPONSE, APPEAL_NEEDS_RESPONSE ->
                "Send the evidence at the payment provider in time. Without an answer the money is lost.";
            case INQUIRY_UNDER_REVIEW, UNDER_REVIEW, APPEAL_UNDER_REVIEW ->
                "Nothing now. The bank decides, which can take 75 days, and we write again.";
            case LOST -> "Do not pay this money back a second time. The ticket is still valid in our program.";
            case WON, INQUIRY_CLOSED -> "Nothing, unless we owe a refund, see above.";
            case PREVENTED ->
                "Look at the payment provider whether the customer has got the money. The ticket is still valid in our"
                        + " program.";
            case UNKNOWN -> "Look at the payment provider. Pay nothing back by hand until you know how it stands.";
        };
    }
}
