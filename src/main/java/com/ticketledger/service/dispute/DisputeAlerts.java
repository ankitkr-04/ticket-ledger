package com.ticketledger.service.dispute;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Dispute;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Refund;
import com.ticketledger.domain.event.AdminAlertEvent;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.service.dispute.CustomerMoney.Balance;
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

    private final CustomerMoney customerMoney;
    private final RefundRepository refundRepository;
    private final BookingSeatRepository bookingSeatRepository;

    AdminAlertEvent paymentIsNamed(Dispute dispute) {
        return alert("The payment of a dispute is known now", dispute, null);
    }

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
                        payment == null ? unknownPayment(providerChargeId) : about(payment),
                        whatToDo(dispute)));
    }

    private static String inWords(@Nullable String fromProvider) {
        return fromProvider == null ? "not named" : Texts.withoutLinks(fromProvider);
    }

    private static String unknownPayment(@Nullable String providerChargeId) {
        return "Payment: the provider has not named it. Charge there: %s. Find the booking by that before you pay anybody back."
                .formatted(Objects.requireNonNullElse(providerChargeId, "not named"));
    }

    private String about(Payment payment) {
        Booking booking = payment.getBooking();
        Balance balance = customerMoney.of(payment);
        return """
                Booking: %s
                Payment: %s, at the provider %s over %s %s%s
                Refund: %s
                Ticket: %s
                Entry: %s
                All disputes of this payment:
                %s""".formatted(
                        booking.getId(),
                        payment.getId(),
                        payment.getProviderTransactionId(),
                        payment.getAmount(),
                        payment.getCurrency(),
                        payment.getAttemptNumber() == Payment.OPENED_BY_US ? "" : ", a second charge for this booking",
                        refundOf(payment, balance),
                        booking.hasValidTicket()
                                ? "the booking has a valid ticket, and the dispute does not change that."
                                : "the booking has no valid ticket.",
                        bookingSeatRepository.existsCheckedIn(booking.getId())
                                ? "somebody has come in with a ticket of this booking. That is useful evidence."
                                : "nobody has come in with a ticket of this booking.",
                        balance.disputeLines());
    }

    private String refundOf(Payment payment, Balance balance) {
        String twice = balance.customerMayHaveTooMuch() ? "MONEY TWICE. " : "";
        String known = payment.getKnownRefunds().isEmpty()
                ? ""
                : " Known at the provider: " + String.join(", ", payment.getKnownRefunds()) + ".";
        return twice
                + refundRepository
                        .findNotRefusedOfPayment(payment.getId())
                        .map(refund -> describe(refund, balance))
                        .orElse(paid(balance))
                + known;
    }

    private static String describe(Refund refund, Balance balance) {
        String money = refund.getAmount() + " " + refund.getCurrency();
        return switch (refund.getStatus()) {
            case SUCCEEDED -> {
                Instant finishedAt = refund.getFinishedAt();
                String when = finishedAt == null ? "" : ", closed on " + TIME.format(finishedAt);
                boolean bankHasPaid = balance.notPaidByUs().signum() > 0;
                yield "One over %s%s. %s%s"
                        .formatted(
                                money,
                                when,
                                paid(balance),
                                bankHasPaid ? " The customer had the rest through the bank." : "");
            }
            case OPEN, PENDING ->
                (balance.bankMayPay() ? "MONEY TWICE, if it works and the bank pays too. " : "")
                        + "One over %s is running.".formatted(money);
            case NEEDS_PERSON -> "One over %s waits for you. %s".formatted(money, balance.nextStep());
            case REFUSED -> throw new IllegalStateException("The query leaves refused refunds out");
        };
    }

    private static String paid(Balance balance) {
        return balance.paidByUs().signum() == 0
                ? "We have paid nothing back."
                : "The customer has got %s %s back from us. Prove that to the bank."
                        .formatted(balance.paidByUs(), balance.currency());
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
            case LOST -> "Do not pay this money back a second time.";
            case WON, INQUIRY_CLOSED -> "Nothing, unless a refund waits for you above.";
            case PREVENTED -> "Look at the payment provider whether the customer has got the money.";
            case UNKNOWN -> "Look at the payment provider. Pay nothing back by hand until you know how it stands.";
        };
    }
}
