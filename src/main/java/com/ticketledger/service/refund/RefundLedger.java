package com.ticketledger.service.refund;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.RefundProperties;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Refund;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.domain.enums.RefundKind;
import com.ticketledger.domain.enums.RefundStatus;
import com.ticketledger.domain.enums.SettlementMethod;
import com.ticketledger.domain.enums.ShowCancelReason;
import com.ticketledger.domain.enums.UserRole;
import com.ticketledger.domain.event.AdminAlertEvent;
import com.ticketledger.domain.event.AutomaticRefundEvent;
import com.ticketledger.domain.event.BookingRefundedEvent;
import com.ticketledger.domain.event.CustomerRefundRefusedEvent;
import com.ticketledger.domain.event.MoneyBackThroughBankEvent;
import com.ticketledger.domain.event.SecondChargeRefundedEvent;
import com.ticketledger.domain.event.TicketOfCancelledShowEvent;
import com.ticketledger.domain.repository.AdminTheaterAccessRepository;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.common.Money;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.booking.SeatOwnershipService;
import com.ticketledger.service.dispute.CustomerMoney;
import com.ticketledger.service.dispute.CustomerMoney.Balance;
import com.ticketledger.service.gateway.ProviderRefund;
import com.ticketledger.service.gateway.RefundAnswer;
import com.ticketledger.service.gateway.RefundAnswer.Accepted;
import com.ticketledger.service.gateway.RefundAnswer.Refused;
import com.ticketledger.service.gateway.RefundAnswer.Unclear;
import com.ticketledger.service.gateway.RefundOrder;
import com.ticketledger.service.report.InternalTexts;
import com.ticketledger.service.rights.AdminAuditLogService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Keeps the books of a refund: the row, the booking, the payment, the seats and the audit entry change together.
 * Nothing here calls Stripe, because every method runs inside a transaction.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RefundLedger {

    private static final int MOST_DOUBLINGS = 20;
    private static final double SPREAD = 0.2;
    private static final Duration PAUSE_AFTER_SILENCE = Duration.ofDays(1);
    private static final String CUSTOMER_CANCELLED = "The customer has cancelled the booking.";
    private static final String SECOND_CHARGE_HINT =
            "\nThe customer was charged twice, and this is the second payment. The ticket is not affected.";

    private final RefundRepository refundRepository;
    private final PaymentRepository paymentRepository;
    private final BookingRepository bookingRepository;
    private final ShowtimeRepository showtimeRepository;
    private final UserRepository userRepository;
    private final AdminTheaterAccessRepository adminTheaterAccessRepository;
    private final SeatOwnershipService seatOwnershipService;
    private final CustomerMoney customerMoney;
    private final AdminAuditLogService adminAuditLogService;
    private final ApplicationEventPublisher eventPublisher;
    private final RefundProperties properties;

    /**
     * A refund that the caller may work on alone for a while.
     *
     * @param maySend false if Stripe has accepted it, or could have forgotten our idempotency key
     */
    public record Claim(PaymentProvider provider, RefundOrder order, boolean maySend) {}

    /** The caller holds the locks on the payment and the booking. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID requestByAdmin(Booking booking, Payment payment, String reason, UUID adminId, UUID requestKey) {
        Refund refund = newRefund(RefundKind.ADMIN, booking, payment, reason);
        refund.setRequestedBy(userRepository.getReferenceById(adminId));
        refund.setRequestKey(requestKey);
        refundRepository.save(refund);

        booking.transitionTo(BookingStatus.REFUND_INITIATED);
        adminAuditLogService.logRefundStarted(refund, adminId, requestKey);
        return refund.getId();
    }

    /**
     * The seats stay sold until the money is paid back. The caller holds the locks on the payment and the booking, and
     * has checked that the customer may still cancel.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestByCustomer(Booking booking, Payment payment) {
        requirePaid(payment);
        Refund refund = refundRepository.save(newRefund(RefundKind.CUSTOMER, booking, payment, CUSTOMER_CANCELLED));
        booking.transitionTo(BookingStatus.REFUND_INITIATED);
        eventPublisher.publishEvent(new AutomaticRefundEvent(refund.getId()));
    }

    /**
     * The caller holds the locks on the payment and the booking. Leaves the refund to the job: a full cinema at once
     * would take all connections of the database and pass the request limit of the provider.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestForCancelledShow(Booking booking, Payment payment) {
        requirePaid(payment);
        ShowCancelReason reason = Objects.requireNonNull(booking.getShowtime().getCancelReason());
        refundRepository.save(newRefund(RefundKind.SHOW_CANCELLED, booking, payment, reason.getTextForCustomers()));
        booking.transitionTo(BookingStatus.REFUND_REQUIRED);
        seatOwnershipService.release(booking.getId());
        tellOfCancelledShow(booking, payment);
    }

    /**
     * Does not touch a refund that runs already. The caller holds the locks on the payment and the booking, and the
     * reason saved there says that the customer knows.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void tellOfCancelledShow(Booking booking, Payment payment) {
        ShowCancelReason reason = Objects.requireNonNull(booking.getShowtime().getCancelReason());
        booking.setSystemCancellationReason(reason.getTextForCustomers());
        eventPublisher.publishEvent(new TicketOfCancelledShowEvent(
                booking.getId(),
                emailOfCustomer(booking),
                new Money(payment.getAmount(), payment.getCurrency()),
                reason));
    }

    /** The caller holds the locks on the payment and the booking. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestForLatePayment(Booking booking, Payment payment, String reason) {
        Refund refund = newRefund(RefundKind.LATE_PAYMENT, booking, payment, reason);
        refundRepository.save(refund);

        booking.transitionTo(BookingStatus.REFUND_REQUIRED);
        booking.setSystemCancellationReason(reason);
        adminAuditLogService.logLatePaymentRefused(booking, reason);
        eventPublisher.publishEvent(new AutomaticRefundEvent(refund.getId()));
    }

    /**
     * For a payment over other money than we asked for. Something is wrong that we do not understand, so we do not pay
     * back by ourselves. The caller holds the locks on the payment and the booking, and the hold is over.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestFromPerson(Booking booking, Payment payment, Money received, String reason) {
        Refund request = newRefund(RefundKind.LATE_PAYMENT, booking, payment, reason);
        request.setAmount(received.amount());
        request.setCurrency(received.currency());
        request.setStatus(RefundStatus.NEEDS_PERSON);
        request.setLastError(reason);
        Refund refund = refundRepository.save(request);

        booking.transitionTo(BookingStatus.REFUND_REQUIRED);
        booking.transitionTo(BookingStatus.REFUND_REQUIRED_MANUAL);
        booking.setSystemCancellationReason(reason);
        adminAuditLogService.logLatePaymentRefused(booking, reason);
        alertWhoCanSettle(refund, "A customer has paid a wrong amount and is owed the money", reason);
    }

    /**
     * For a charge that we did not open, on top of the one that we did. The caller holds the locks on the payment that
     * we opened and on the booking, and has just saved the second charge.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestForSecondCharge(Booking booking, Payment secondCharge, String reason) {
        Refund refund = refundRepository.save(newRefund(RefundKind.DUPLICATE_PAYMENT, booking, secondCharge, reason));
        eventPublisher.publishEvent(new AutomaticRefundEvent(refund.getId()));
    }

    /** @return empty if somebody else works on it, or it is not due or already finished */
    @Transactional
    public Optional<Claim> claim(UUID refundId) {
        Instant now = Instant.now();
        if (refundRepository.claim(refundId, now, now.plus(properties.lease())) == 0) {
            return Optional.empty();
        }
        Refund refund = refundRepository.findById(refundId).orElseThrow();
        boolean keyIsRemembered = now.isBefore(startOf(refund).plus(properties.sendFor()));
        return Optional.of(new Claim(
                refund.getPayment().getProvider(),
                orderOf(refund),
                refund.getStatus() == RefundStatus.OPEN && keyIsRemembered));
    }

    /**
     * Reserves the second look at a refund that the provider has paid. Never leads to a new payment.
     *
     * @return empty if somebody else has it, or it is not due or not needed any more
     */
    @Transactional
    public Optional<Claim> claimLook(UUID refundId) {
        Instant now = Instant.now();
        if (refundRepository.claimLook(refundId, now, now.plus(properties.lease())) == 0) {
            return Optional.empty();
        }
        Refund refund = refundRepository.findById(refundId).orElseThrow();
        return Optional.of(new Claim(refund.getPayment().getProvider(), orderOf(refund), false));
    }

    /**
     * Whatever came out of it: the next one is planned, if there is one left.
     *
     * @param answered false if the provider was silent. Then the last look is repeated, because it has not happened.
     */
    @Transactional
    public void endLook(UUID refundId, boolean answered) {
        Refund refund = refundRepository.findByIdWithLock(refundId).orElseThrow();
        Instant finishedAt = refund.getFinishedAt();
        boolean isStillPaid = refund.getStatus() == RefundStatus.SUCCEEDED && refund.getSettledAt() == null;
        if (!isStillPaid || finishedAt == null) {
            refund.setLookAgainAt(null);
            return;
        }
        Instant now = Instant.now();
        Instant next = properties.nextLook(finishedAt, now);
        refund.setLookAgainAt(next == null && !answered ? now.plus(PAUSE_AFTER_SILENCE) : next);
    }

    /**
     * For a look at the provider before a person settles this refund. Changes and reserves nothing.
     *
     * @throws ApplicationException unless the refund waits for a person
     */
    @Transactional(readOnly = true)
    public Claim lookAtOpenForSettling(UUID refundId) {
        Refund refund = refundRepository.findById(refundId).orElseThrow(() -> notFound(refundId));
        requireOpenForSettling(refund);
        return new Claim(refund.getPayment().getProvider(), orderOf(refund), false);
    }

    /**
     * What a person has done outside of our program.
     *
     * @param reference names that payment, or null
     * @param paidByProvider all that the provider lists as paid
     * @param understood the person has read that the provider has paid a part
     * @param understoodDispute the person has read what the disputes mean
     */
    public record Settlement(
            SettlementMethod how,
            @Nullable String reference,
            List<ProviderRefund> paidByProvider,
            boolean understood,
            boolean understoodDispute) {}

    /**
     * A person has paid the customer back, or the customer has the money through the bank.
     *
     * @throws ApplicationException if the refund does not wait for a person any more, or something speaks against it
     *     that the person has not read; then nothing is changed
     */
    @Transactional
    public void settle(UUID refundId, Settlement settlement, UUID ownerId) {
        Refund refund = lockWithOwners(refundId);
        requireOpenForSettling(refund);
        Payment payment = refund.getPayment();
        payment.forgetPaidRefundsExcept(settlement.paidByProvider().stream()
                .map(ProviderRefund::providerRefundId)
                .toList());
        settlement.paidByProvider().forEach(part -> note(payment, part));
        Balance balance = customerMoney.of(refund);
        requireAllowed(settlement, balance);

        countWhatThePersonPaid(settlement, refund, balance);
        requireThatNothingIsLeft(settlement, refund, balance);
        refund.setSettledBy(userRepository.getReferenceById(ownerId));
        refund.setSettledAt(Instant.now());
        refund.setSettledHow(settlement.how());
        refund.setSettledReference(settlement.reference());
        adminAuditLogService.logRefundSettled(refund, ownerId);
        closeAsPaid(refund, null);
    }

    private static void requireAllowed(Settlement settlement, Balance balance) {
        BigDecimal notCovered = balance.notCoveredByEndedDisputes();
        if (settlement.how() == SettlementMethod.DISPUTE && (!balance.bankMayPay() || notCovered.signum() > 0)) {
            throw new ApplicationException(
                    ErrorCode.DISPUTE_COVERS_TOO_LITTLE, Map.of("stillOwed", balance.money(notCovered)));
        }
        Map<String, Object> context = new HashMap<>();
        List<String> warnings = new ArrayList<>();
        if (!settlement.understood() && !settlement.paidByProvider().isEmpty()) {
            BigDecimal alreadyPaid = settlement.paidByProvider().stream()
                    .map(ProviderRefund::amount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            String rest = balance.stillOwed().signum() > 0
                    ? "Pay only the rest, %s %s.".formatted(balance.stillOwed(), balance.currency())
                    : "Nothing is left to pay.";
            warnings.add("The payment provider has paid back %s %s already. %s Then send \"understood\": true."
                    .formatted(alreadyPaid, balance.currency(), rest));
            context.put("alreadyPaid", balance.money(alreadyPaid));
            context.put("rest", balance.money(balance.stillOwed()));
        }
        if (!settlement.understoodDispute() && balance.bankMayPay()) {
            warnings.add(balance.disputeWarning() + "\n" + balance.nextStep()
                    + "\nTo go on all the same, also send \"understoodDispute\": true.");
        }
        if (!warnings.isEmpty()) {
            context.put("warning", String.join("\n", warnings));
            throw new ApplicationException(ErrorCode.WARNING_NOT_CONFIRMED, context);
        }
    }

    /** Whoever pays by hand although the bank has paid all of it has read the warning, so they have paid all of it. */
    private static void countWhatThePersonPaid(Settlement settlement, Refund refund, Balance balance) {
        Payment payment = refund.getPayment();
        String reference = settlement.reference();
        BigDecimal left = balance.stillOwed().signum() > 0 ? balance.stillOwed() : balance.notPaidByUs();
        switch (settlement.how()) {
            case DISPUTE -> left = BigDecimal.ZERO;
            case PROVIDER_DASHBOARD -> {
                if (reference != null && payment.isKnownAsPaid(reference)) {
                    left = BigDecimal.ZERO;
                } else if (reference != null) {
                    payment.noteRefund(reference, ProviderRefundState.SUCCEEDED, left);
                }
            }
            case BANK_TRANSFER, CASH, OTHER ->
                refund.setPaidByHand(refund.getPaidByHand().add(left));
        }
        refund.setLeftToPay(left);
    }

    /** The person may have named a refund that failed, or a part that was counted before. */
    private void requireThatNothingIsLeft(Settlement settlement, Refund refund, Balance before) {
        String reference = settlement.reference();
        boolean hasFailed = settlement.how() == SettlementMethod.PROVIDER_DASHBOARD
                && reference != null
                && refund.hasFailed(reference);
        if (hasFailed || customerMoney.of(refund).notCoveredByEndedDisputes().signum() > 0) {
            throw new ApplicationException(
                    ErrorCode.REFERENCE_COVERS_TOO_LITTLE, Map.of("stillOwed", before.money(before.stillOwed())));
        }
    }

    /** Payment, booking, refund, and only then the dispute: called before the dispute is changed. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForDispute(UUID refundId) {
        lockWithOwners(refundId);
    }

    /**
     * Counts again what is owed, after a dispute has changed. The caller has called {@link #lockForDispute} and tells
     * the owner. A finished refund waits for a person again if the customer had a part of it through a dispute that is
     * won now.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recount(UUID refundId) {
        Refund refund = refundRepository.findById(refundId).orElseThrow();
        if (refund.getStatus() == RefundStatus.NEEDS_PERSON) {
            countWhatIsOwed(refund);
            return;
        }
        BigDecimal throughBank = refund.getThroughBank();
        boolean isBankMoneyGone = refund.getStatus() == RefundStatus.SUCCEEDED
                && throughBank != null
                && throughBank.signum() > 0
                && !customerMoney.of(refund).mayBeCoveredByBank();
        if (isBankMoneyGone) {
            openAgain(refund);
            refund.setSettledBy(null);
            refund.setSettledAt(null);
            refund.setSettledHow(null);
            refund.setSettledReference(null);
            waitForPerson(refund, "The customer had money through a dispute that we have won now");
        }
    }

    private Balance countWhatIsOwed(Refund refund) {
        Balance balance = customerMoney.of(refund);
        refund.setLeftToPay(balance.stillOwed());
        return balance;
    }

    private static boolean note(Payment payment, ProviderRefund found) {
        return payment.noteRefund(found.providerRefundId(), found.status(), found.amount());
    }

    /**
     * The provider has paid it after all, perhaps in several parts.
     *
     * @throws ApplicationException if the refund does not wait for a person any more, or a message has told us in the
     *     meantime that one of them failed; then nothing is changed
     */
    @Transactional
    public void recordPaidByProvider(UUID refundId, List<ProviderRefund> paid) {
        Refund refund = lockWithOwners(refundId);
        requireOpenForSettling(refund);
        if (paid.stream().anyMatch(found -> refund.hasFailed(found.providerRefundId()))) {
            throw new ApplicationException(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE);
        }
        ProviderRefund biggest = Collections.max(paid, Comparator.comparing(ProviderRefund::amount));
        paid.forEach(found -> note(refund.getPayment(), found));
        finish(refund, biggest.providerRefundId());
    }

    private static void requireOpenForSettling(Refund refund) {
        if (refund.getStatus() != RefundStatus.NEEDS_PERSON) {
            throw new ApplicationException(
                    ErrorCode.REFUND_NOT_OPEN_FOR_SETTLING, Map.of("status", refund.getStatus()));
        }
    }

    private static ApplicationException notFound(UUID refundId) {
        return new ApplicationException(ErrorCode.REFUND_NOT_FOUND, Map.of("refundId", refundId));
    }

    private static RefundOrder orderOf(Refund refund) {
        return new RefundOrder(
                refund.getId(),
                refund.getPayment().requireProviderTransactionId(),
                refund.getAmount(),
                refund.getCurrency(),
                refund.getProviderIdempotencyKey(),
                refund.getProviderRefundId());
    }

    /** Safe to call twice, late and in any order: what is finished stays as it is, apart from a refund that failed. */
    @Transactional
    public void record(UUID refundId, RefundAnswer answer) {
        Refund refund = lockWithOwners(refundId);
        switch (answer) {
            case Accepted(ProviderRefund found) -> recordFound(refund, found);
            case Refused(String reason) when refund.getStatus() == RefundStatus.OPEN -> refuse(refund, reason);
            case Refused(String reason) -> repeatLater(refund, reason);
            case Unclear(String reason) -> repeatLater(refund, reason);
        }
    }

    /**
     * For a refund whose result could not be saved. Touches only its own row, because one of the others may be the
     * cause. The next attempt asks Stripe again and finds what was not saved.
     */
    @Transactional
    public void recordOwnFailure(UUID refundId, String error) {
        Refund refund = refundRepository.findByIdWithLock(refundId).orElseThrow();
        if (!refund.isInProgress()) {
            return;
        }
        postpone(refund, error);
        if (isOverdue(refund)) {
            alertOnce(refund, "A refund cannot be saved", error);
        }
    }

    private static void requirePaid(Payment payment) {
        if (payment.getStatus() != PaymentStatus.SUCCESS) {
            throw new IllegalStateException("There is a ticket, but payment " + payment.getId() + " is not paid");
        }
    }

    private Refund newRefund(RefundKind kind, Booking booking, Payment payment, String reason) {
        payment.requireProviderTransactionId();
        Refund refund = new Refund();
        refund.setBooking(booking);
        refund.setPayment(payment);
        refund.setTheater(booking.getShowtime().getScreen().getTheater());
        refund.setAmount(payment.getAmount());
        refund.setCurrency(payment.getCurrency());
        refund.setKind(kind);
        refund.setReason(reason);
        refund.setBookingStatusBefore(booking.getStatus());
        refund.setProviderIdempotencyKey("refund-" + refund.getId());
        refund.setNextAttemptAt(Instant.now());
        return refund;
    }

    /** Payment, booking, refund: the lock order of docs/booking-lifecycle.md. */
    private Refund lockWithOwners(UUID refundId) {
        RefundRepository.Owners owners = refundRepository.findOwners(refundId).orElseThrow();
        paymentRepository.findByIdWithLock(owners.getPaymentId());
        bookingRepository.findByIdWithLock(owners.getBookingId());
        return refundRepository.findByIdWithLock(refundId).orElseThrow();
    }

    private void recordFound(Refund refund, ProviderRefund found) {
        if (refund.getSettledAt() != null) {
            reportAfterSettling(refund, found);
        } else if (found.status() == ProviderRefundState.FAILED) {
            recordFailed(refund, found);
        } else if (refund.hasFailed(found.providerRefundId())) {
            log.info("Refund {}: ignoring an old message about {}", refund.getId(), found.providerRefundId());
        } else if (refund.getStatus() == RefundStatus.NEEDS_PERSON) {
            recordForPerson(refund, found);
        } else if (found.amount().compareTo(refund.getAmount()) < 0) {
            log.warn("Refund {}: {} pays only {}", refund.getId(), found.providerRefundId(), found.amount());
            recordPart(refund, found);
        } else if (refund.getStatus() == RefundStatus.REFUSED) {
            alertOnceAbout(
                    found,
                    refund,
                    "Stripe pays a refund that it had refused",
                    "The customer gets the money as " + found.providerRefundId() + ", and the booking has "
                            + (refund.getBooking().hasValidTicket() ? "a valid ticket." : "no valid ticket."));
        } else if (found.status() == ProviderRefundState.SUCCEEDED) {
            note(refund.getPayment(), found);
            finish(refund, found.providerRefundId());
        } else if (refund.isInProgress()) {
            refund.setStatus(RefundStatus.PENDING);
            refund.setProviderRefundId(found.providerRefundId());
            repeatLater(refund, "Stripe has not finished it");
        }
    }

    /** Several parts, also one from the bank, can pay all of it together. */
    private void recordForPerson(Refund refund, ProviderRefund found) {
        boolean isNews = note(refund.getPayment(), found);
        Balance balance = countWhatIsOwed(refund);
        boolean isPaid = found.status() == ProviderRefundState.SUCCEEDED;
        if (isPaid && balance.stillOwed().signum() == 0) {
            finish(refund, found.providerRefundId());
        } else if (isNews && found.amount().compareTo(refund.getAmount()) < 0) {
            alertWhoCanSettle(
                    refund,
                    "Only a part of a refund was paid at the provider",
                    partOf(refund, found) + (isPaid ? "" : " It is not finished, so wait before you pay by hand."));
        }
    }

    private void recordPart(Refund refund, ProviderRefund found) {
        if (refund.getStatus() == RefundStatus.REFUSED) {
            alertOnceAbout(
                    found,
                    refund,
                    "A customer gets a part of the money, and the ticket may be valid",
                    partOf(refund, found) + " The refund was refused before. "
                            + (refund.getBooking().hasValidTicket()
                                    ? "The ticket is valid."
                                    : "The booking has no valid ticket."));
        } else {
            repeatLater(refund, "Stripe has a refund over only " + found.amount());
        }
    }

    private static String partOf(Refund refund, ProviderRefund found) {
        return "%s pays %s of %s %s as %s."
                .formatted(
                        found.providerRefundId(),
                        found.amount(),
                        refund.getAmount(),
                        refund.getCurrency(),
                        found.status());
    }

    /** A person has paid already, so the books stay as they are, and only a person can find out what is true. */
    private void reportAfterSettling(Refund refund, ProviderRefund found) {
        String providerRefundId = found.providerRefundId();
        boolean failed = found.status() == ProviderRefundState.FAILED;
        boolean isNamed = !failed && providerRefundId.equals(refund.getSettledReference());
        BigDecimal missing = refund.requireLeftToPay().subtract(found.amount());
        boolean isKnown = refund.hasFailed(providerRefundId) || (isNamed && missing.signum() == 0);
        if (isKnown) {
            log.info("Refund {}: {} is known, and it was settled by hand", refund.getId(), providerRefundId);
            return;
        }
        if (isNamed && missing.signum() > 0) {
            alertOnceAbout(
                    found,
                    refund,
                    "A customer may have too little: the refund that settled it pays only a part",
                    "%s pays %s, so %s %s are missing, unless you have paid them in another way."
                            .formatted(providerRefundId, found.amount(), missing, refund.getCurrency()));
            return;
        }
        if (failed) {
            rememberFailure(refund, providerRefundId);
        }
        alertOnceAbout(
                found,
                refund,
                failed
                        ? "A refund failed at the provider after it was settled by hand"
                        : "A customer may be paid twice: the provider pays a refund that was settled by hand",
                "The provider reports %s over %s as %s. It was settled by hand: %s, reference %s. Compare both."
                        .formatted(
                                providerRefundId,
                                found.amount(),
                                found.status(),
                                refund.getSettledHow(),
                                Objects.requireNonNullElse(refund.getSettledReference(), "none")));
    }

    private static void rememberFailure(Refund refund, String providerRefundId) {
        List<String> failed = new ArrayList<>(refund.getFailedProviderRefundIds());
        failed.add(providerRefundId);
        refund.setFailedProviderRefundIds(failed);
    }

    private void recordFailed(Refund refund, ProviderRefund found) {
        String providerRefundId = found.providerRefundId();
        boolean isNews = !refund.hasFailed(providerRefundId);
        if (isNews) {
            rememberFailure(refund, providerRefundId);
            note(refund.getPayment(), found);
        }

        String reason = "Stripe could not pay out %s: %s"
                .formatted(providerRefundId, Objects.requireNonNullElse(found.failureReason(), "no reason given"));
        String current = refund.getProviderRefundId();
        boolean isCurrent =
                current == null ? refund.getId().equals(found.refundId()) : current.equals(providerRefundId);
        switch (refund.getStatus()) {
            case OPEN, PENDING -> {
                if (isCurrent) {
                    refuse(refund, reason);
                }
            }
            case SUCCEEDED -> {
                if (isCurrent) {
                    takeBackSuccess(refund, reason);
                } else if (isNews && found.amount().compareTo(refund.getAmount()) < 0) {
                    alertWhoCanSettle(refund, "A part of a refund failed that may count as paid", reason);
                }
            }
            case NEEDS_PERSON -> {
                if (isNews) {
                    countWhatIsOwed(refund);
                    alertWhoCanSettle(refund, "A refund by hand failed too", reason);
                }
            }
            case REFUSED -> {}
        }
    }

    private void finish(Refund refund, String providerRefundId) {
        if (refund.getStatus() == RefundStatus.SUCCEEDED) {
            return;
        }
        refund.setProviderRefundId(providerRefundId);
        adminAuditLogService.logRefundCompleted(refund, providerRefundId);
        closeAsPaid(refund, providerRefundId);
        Instant now = Instant.now();
        refund.setLookAgainAt(properties.nextLook(now, now));
    }

    /** @param providerRefundId null if the provider has not paid it */
    private void closeAsPaid(Refund refund, @Nullable String providerRefundId) {
        BigDecimal throughBank = customerMoney.of(refund).notPaidByUs();
        refund.setThroughBank(throughBank);
        refund.setStatus(RefundStatus.SUCCEEDED);
        refund.setLastError(null);
        refund.setFinishedAt(Instant.now());

        Payment payment = refund.getPayment();
        payment.setStatus(PaymentStatus.REFUNDED);
        payment.setProviderRefundId(providerRefundId);

        Booking booking = refund.getBooking();
        String email = emailOfCustomer(booking);
        Money amount = new Money(refund.getAmount(), refund.getCurrency());
        boolean isSecondCharge = isSecondCharge(refund);
        if (!isSecondCharge) {
            booking.transitionTo(BookingStatus.REFUNDED);
            seatOwnershipService.release(booking.getId());
        }
        if (throughBank.signum() > 0) {
            Money paidByUs = new Money(refund.getAmount().subtract(throughBank), refund.getCurrency());
            eventPublisher.publishEvent(
                    new MoneyBackThroughBankEvent(booking.getId(), email, paidByUs, isSecondCharge));
        } else if (isSecondCharge) {
            eventPublisher.publishEvent(new SecondChargeRefundedEvent(booking.getId(), email, amount));
        } else {
            eventPublisher.publishEvent(
                    new BookingRefundedEvent(booking.getId(), email, amount, refund.getReason(), Instant.now()));
        }
    }

    /** Its booking and seats belong to another payment, so nothing here may touch them. */
    private static boolean isSecondCharge(Refund refund) {
        return refund.getKind() == RefundKind.DUPLICATE_PAYMENT;
    }

    /** Stripe did not pay. A ticket becomes valid again; everybody else has no ticket for it, so we still owe it. */
    private void refuse(Refund refund, String reason) {
        if (!canTicketComeBack(refund)) {
            askForPerson(refund, reason);
            return;
        }
        refund.setStatus(RefundStatus.REFUSED);
        refund.setLastError(reason);
        refund.setFinishedAt(Instant.now());
        refund.getBooking().transitionTo(refund.getBookingStatusBefore());
        adminAuditLogService.logRefundFailed(refund, reason);
        alertWhoAsked(
                refund,
                "Refund refused, the ticket is valid again",
                reason + "\nDo not pay in Stripe's dashboard alone, because the ticket would stay valid. "
                        + (customerMoney.of(refund).bankMayPay()
                                ? "Ask for the refund here again only if the dispute ends without money for the customer."
                                : "Ask for the refund here again, with a new key."));
        if (refund.getKind() == RefundKind.CUSTOMER) {
            Booking booking = refund.getBooking();
            eventPublisher.publishEvent(new CustomerRefundRefusedEvent(
                    booking.getId(), emailOfCustomer(booking), new Money(refund.getAmount(), refund.getCurrency())));
        }
    }

    /** The lock keeps the show from being cancelled until we are done. The job would find the ticket, but not our mail. */
    private boolean canTicketComeBack(Refund refund) {
        boolean wasTicket = refund.getKind() == RefundKind.ADMIN || refund.getKind() == RefundKind.CUSTOMER;
        return wasTicket
                && showtimeRepository
                        .findByIdWithSharedLock(
                                refund.getBooking().getShowtime().getId())
                        .filter(show -> !show.isCancelled() && !beganDuring(refund, show))
                        .isPresent();
    }

    /** The customer may have stayed at home, believing that the ticket was given back. */
    private static boolean beganDuring(Refund refund, Showtime show) {
        Instant start = show.getStartTime();
        return start.isAfter(refund.getCreatedAt()) && !start.isAfter(Instant.now());
    }

    /** The seat is free or sold again since, so the ticket cannot come back. Never touch seats here. */
    private void takeBackSuccess(Refund refund, String reason) {
        openAgain(refund);
        askForPerson(refund, reason);
    }

    private static void openAgain(Refund refund) {
        Payment payment = refund.getPayment();
        payment.setStatus(PaymentStatus.SUCCESS);
        payment.setProviderRefundId(null);
        refund.setFinishedAt(null);
        refund.setLookAgainAt(null);
        refund.setThroughBank(null);
    }

    private void askForPerson(Refund refund, String reason) {
        Balance balance = waitForPerson(refund, reason);
        alertWhoCanSettle(
                refund,
                balance.bankMayPay()
                        ? "A refund needs you, but look at the dispute before you pay"
                        : "A customer is owed money, look at Stripe before you pay",
                reason);
    }

    private Balance waitForPerson(Refund refund, String reason) {
        if (!isSecondCharge(refund)) {
            Booking booking = refund.getBooking();
            booking.transitionTo(
                    booking.getStatus() == BookingStatus.REFUND_INITIATED
                            ? BookingStatus.REFUND_FAILED
                            : BookingStatus.REFUND_REQUIRED_MANUAL);
        }
        refund.setStatus(RefundStatus.NEEDS_PERSON);
        refund.setLastError(reason);
        adminAuditLogService.logRefundFailed(refund, reason);
        return countWhatIsOwed(refund);
    }

    private void repeatLater(Refund refund, String reason) {
        if (!refund.isInProgress()) {
            return;
        }
        postpone(refund, reason);
        if (!isOverdue(refund)) {
            return;
        }
        if (refund.getStatus() == RefundStatus.OPEN) {
            askForPerson(refund, "No clear answer in time. " + reason);
        } else {
            alertOnce(refund, "A refund is still not finished at Stripe", reason);
        }
    }

    private void postpone(Refund refund, String reason) {
        refund.setLastError(reason);
        refund.setNextAttemptAt(Instant.now().plus(pauseAfter(refund.getAttempts())));
    }

    /** With some chance in it, so that refunds which failed together do not all come back together. */
    private Duration pauseAfter(int attempts) {
        long doublings = 1L << Math.clamp(attempts - 1L, 0, MOST_DOUBLINGS);
        Duration pause = properties.firstPause().multipliedBy(doublings);
        Duration capped = pause.compareTo(properties.longestPause()) > 0 ? properties.longestPause() : pause;
        long spread =
                (long) (capped.toMillis() * SPREAD * ThreadLocalRandom.current().nextDouble());
        return capped.plusMillis(spread);
    }

    private boolean isOverdue(Refund refund) {
        return !Instant.now().isBefore(startOf(refund).plus(properties.alertAfter()));
    }

    /** A refund that waited because no server was running has not used up its time. */
    private static Instant startOf(Refund refund) {
        return Objects.requireNonNullElse(refund.getFirstSentAt(), refund.getCreatedAt());
    }

    private void alertOnce(Refund refund, String subject, String reason) {
        if (refund.getAlertedAt() == null) {
            alertWhoCanSettle(refund, subject, reason);
        }
    }

    /** The provider sends several messages about one refund. A person hears once of each of its states. */
    private void alertOnceAbout(ProviderRefund found, Refund refund, String subject, String reason) {
        if (note(refund.getPayment(), found)) {
            alertWhoCanSettle(refund, subject, reason);
        } else {
            log.info("Refund {}: a person knows of {}, {}", refund.getId(), found.providerRefundId(), found.status());
        }
    }

    /** Not the admin who asked for the refund: only the owner can settle it and look at the provider. */
    private void alertWhoCanSettle(Refund refund, String subject, String reason) {
        alert(null, refund, subject, reason);
    }

    /** The admin who asked, because they can ask for the refund again. */
    private void alertWhoAsked(Refund refund, String subject, String reason) {
        alert(emailOfAdmin(refund), refund, subject, reason);
    }

    /** @param recipient null for the alert address of the platform, the only one that may read IDs of the provider */
    private void alert(@Nullable String recipient, Refund refund, String subject, String reason) {
        refund.setAlertedAt(Instant.now());
        Balance balance = customerMoney.of(refund);
        List<String> lines = new ArrayList<>(List.of(reason, balance.disputeLines()));
        if (refund.getStatus() == RefundStatus.NEEDS_PERSON) {
            lines.add(balance.nextStep());
        }
        lines.removeIf(String::isEmpty);
        String text = String.join("\n", lines);
        String atProvider =
                recipient == null ? "Payment at Stripe: " + refund.getPayment().getProviderTransactionId() + "\n" : "";
        eventPublisher.publishEvent(new AdminAlertEvent(recipient, subject, """
                Booking: %s
                Refund: %s, %s %s
                %sReason: %s%s""".formatted(
                        refund.getBooking().getId(),
                        refund.getId(),
                        refund.getAmount(),
                        refund.getCurrency(),
                        atProvider,
                        recipient == null ? text : InternalTexts.withoutProviderIds(text),
                        isSecondCharge(refund) ? SECOND_CHARGE_HINT : "")));
    }

    private String emailOfCustomer(Booking booking) {
        return userRepository.findEmailAlsoIfDeleted(booking.getUser().getId());
    }

    /** Null also if the admin is gone by now: a mail about this cinema is not for them any more, and nobody would act. */
    private @Nullable String emailOfAdmin(Refund refund) {
        User admin = refund.getRequestedBy();
        if (admin == null) {
            return null;
        }
        UUID bookingId = refund.getBooking().getId();
        return userRepository
                .findById(admin.getId())
                .filter(User::mayLogIn)
                .filter(found -> found.getRole() == UserRole.OWNER || mayWorkInCinemaOf(bookingId, found.getId()))
                .map(User::getEmail)
                .orElse(null);
    }

    private boolean mayWorkInCinemaOf(UUID bookingId, UUID adminId) {
        return bookingRepository
                .findTheaterIdById(bookingId)
                .filter(theaterId -> adminTheaterAccessRepository.existsActive(adminId, theaterId))
                .isPresent();
    }
}
