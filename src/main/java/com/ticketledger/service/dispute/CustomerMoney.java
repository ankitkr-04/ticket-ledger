package com.ticketledger.service.dispute;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.ticketledger.domain.entity.Dispute;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Refund;
import com.ticketledger.domain.enums.DisputeStatus;
import com.ticketledger.domain.enums.RefundStatus;
import com.ticketledger.domain.repository.DisputeRepository;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.dto.common.Money;

import lombok.RequiredArgsConstructor;

/**
 * The only place that says how much of a payment the customer has back, through whom, and how much is still owed. Both
 * we and the bank can give it back, each also a part. Exact while the caller holds the lock on the payment: a new
 * dispute and each change of a refund wait for that.
 */
@Component
@RequiredArgsConstructor
public class CustomerMoney {

    private final DisputeRepository disputeRepository;
    private final RefundRepository refundRepository;

    public Balance of(Refund refund) {
        return balance(refund.getPayment(), refund);
    }

    /** With its refund, if there is one that was not refused. */
    public Balance of(Payment payment) {
        return balance(
                payment,
                refundRepository.findNotRefusedOfPayment(payment.getId()).orElse(null));
    }

    private Balance balance(Payment payment, @Nullable Refund refund) {
        List<Dispute> disputes = disputeRepository.findAllOfPayment(payment.getId());
        return refund == null
                ? new Balance(payment.getAmount(), payment.getCurrency(), payment.paidAtProvider(List.of()), disputes)
                : new Balance(refund.getAmount(), refund.getCurrency(), paidByUs(payment, refund), disputes);
    }

    private static BigDecimal paidByUs(Payment payment, Refund refund) {
        if (refund.getStatus() == RefundStatus.SUCCEEDED) {
            BigDecimal throughBank = refund.getThroughBank();
            return throughBank == null ? refund.getAmount() : refund.getAmount().subtract(throughBank);
        }
        return payment.paidAtProvider(refund.getFailedProviderRefundIds()).add(refund.getPaidByHand());
    }

    /**
     * @param due what the customer gets back in all: the refund, or without one the payment
     * @param paidByUs through the provider or by hand
     * @param disputes all of the payment
     */
    public record Balance(BigDecimal due, String currency, BigDecimal paidByUs, List<Dispute> disputes) {

        /** What neither we nor a lost dispute has paid. Open disputes do not count: nobody knows how they end. */
        public BigDecimal stillOwed() {
            return notNegative(notPaidByUs().subtract(sum(status -> status == DisputeStatus.LOST)));
        }

        public BigDecimal notPaidByUs() {
            return notNegative(due.subtract(paidByUs));
        }

        /**
         * What is left if disputes close the refund. A prevented one counts, because only a person can find out whether
         * the customer got that money. Zero also if one is in another currency, which nobody here can compare.
         */
        public BigDecimal notCoveredByEndedDisputes() {
            return any(Balance::hasEndedForCustomer, false)
                    ? BigDecimal.ZERO
                    : notNegative(notPaidByUs().subtract(sum(Balance::hasEndedForCustomer)));
        }

        /** Whether the bank could still have or bring all that we have not paid. */
        public boolean mayBeCoveredByBank() {
            return any(DisputeStatus::mayPayCustomer, false)
                    || notPaidByUs().compareTo(sum(DisputeStatus::mayPayCustomer)) <= 0;
        }

        public boolean bankMayPay() {
            return disputes.stream().anyMatch(dispute -> dispute.getStatus().mayPayCustomer());
        }

        public boolean customerMayHaveTooMuch() {
            return paidByUs.signum() > 0
                    && (any(DisputeStatus::mayPayCustomer, false)
                            || paidByUs.add(sum(DisputeStatus::mayPayCustomer)).compareTo(due) > 0);
        }

        /** For a refund that waits for a person. */
        public String nextStep() {
            String owed = stillOwed() + " " + currency;
            if (stillOwed().signum() == 0) {
                return "Still owed: nothing. The customer has all of it, so pay nothing. If a part came through the bank,"
                        + " settle the refund with DISPUTE.";
            }
            if (disputes.stream().anyMatch(dispute -> dispute.getStatus().isOpen())) {
                return "Not paid yet: %s. Wait for the end of the dispute before you pay by hand.".formatted(owed);
            }
            if (any(status -> status == DisputeStatus.PREVENTED, true) || any(DisputeStatus::mayPayCustomer, false)) {
                return "Still owed: at most %s. Find out first how much of it the customer has got.".formatted(owed);
            }
            return "Still owed: %s.".formatted(owed);
        }

        /** A line for each dispute, or an empty text. */
        public String disputeLines() {
            return lines(status -> true);
        }

        /** Like {@link #disputeLines}, but only those because of which somebody could pay twice. */
        public String disputeWarning() {
            return lines(DisputeStatus::mayPayCustomer);
        }

        public Money money(BigDecimal amount) {
            return new Money(amount, currency);
        }

        private static boolean hasEndedForCustomer(DisputeStatus status) {
            return status == DisputeStatus.LOST || status == DisputeStatus.PREVENTED;
        }

        private BigDecimal sum(Predicate<DisputeStatus> wanted) {
            return disputes.stream()
                    .filter(dispute -> wanted.test(dispute.getStatus()) && isComparable(dispute))
                    .map(Dispute::getAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        private boolean any(Predicate<DisputeStatus> wanted, boolean comparable) {
            return disputes.stream()
                    .anyMatch(dispute -> wanted.test(dispute.getStatus()) && isComparable(dispute) == comparable);
        }

        private boolean isComparable(Dispute dispute) {
            return dispute.getCurrency().equals(currency);
        }

        private static BigDecimal notNegative(BigDecimal amount) {
            return amount.signum() < 0 ? BigDecimal.ZERO : amount;
        }

        private String lines(Predicate<DisputeStatus> wanted) {
            return disputes.stream()
                    .filter(dispute -> wanted.test(dispute.getStatus()))
                    .map(Balance::line)
                    .collect(Collectors.joining("\n"));
        }

        private static String line(Dispute dispute) {
            String meaning = switch (dispute.getStatus()) {
                case LOST -> "is lost, so the customer has this money through the bank. Do not pay it a second time.";
                case PREVENTED ->
                    "has ended before the bank took the money, so the customer may have it in another way. Look at the"
                            + " payment provider before you pay by hand.";
                case WON -> "is won, so it has brought the customer nothing.";
                case INQUIRY_CLOSED ->
                    "was only a question of the bank and is closed. It has brought the customer nothing.";
                default ->
                    "is open. Do not pay by hand while it is: if it is lost, the customer has the money through the bank.";
            };
            return "The dispute %s over %s %s %s"
                    .formatted(dispute.getProviderDisputeId(), dispute.getAmount(), dispute.getCurrency(), meaning);
        }
    }
}
