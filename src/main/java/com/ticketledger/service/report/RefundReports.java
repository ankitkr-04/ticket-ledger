package com.ticketledger.service.report;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Refund;
import com.ticketledger.domain.entity.Theater;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.RefundStatus;
import com.ticketledger.domain.enums.SettlementMethod;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.common.Money;
import com.ticketledger.dto.refund.AdminRefundDetails;
import com.ticketledger.dto.refund.AdminRefundDetails.NextStep;
import com.ticketledger.dto.refund.AdminRefundDetails.Settlement;
import com.ticketledger.dto.refund.RefundListItem;
import com.ticketledger.dto.refund.RefundListItem.AtProvider;
import com.ticketledger.dto.rights.AdminResponse.TheaterName;
import com.ticketledger.util.Pages;

import lombok.RequiredArgsConstructor;

/** Refunds for the people who look after them. Only reads. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class RefundReports {

    private final RefundRepository refundRepository;
    private final UserRepository userRepository;

    /**
     * Those that are not finished first, then the newest first.
     *
     * @param open null for all
     */
    public ListResponse<RefundListItem> ofTheater(UUID theaterId, @Nullable Boolean open, @Nullable String cursor) {
        RefundCursor last = RefundCursor.parse(cursor);
        int wanted = Pages.LIMIT.max();
        List<Refund> found = new ArrayList<>();
        if (!Boolean.FALSE.equals(open) && last.group() == RefundCursor.UNFINISHED) {
            found.addAll(refundRepository.findUnfinishedOfTheater(theaterId, last.id(), wanted));
        }
        if (!Boolean.TRUE.equals(open) && found.size() < wanted) {
            UUID before = last.group() == RefundCursor.FINISHED ? last.id() : Pages.before(null);
            found.addAll(refundRepository.findFinishedOfTheater(theaterId, before, wanted - found.size()));
        }
        People people = People.find(userRepository, userIdsIn(found));
        return Pages.answerWithCursor(
                found,
                refund -> new RefundCursor(groupOf(refund), refund.getId()).text(),
                refund -> item(refund, people, false));
    }

    /**
     * Of all cinemas, the newest first.
     *
     * @param needsPerson null for all
     */
    public ListResponse<RefundListItem> ofPlatform(@Nullable Boolean needsPerson, @Nullable UUID cursor) {
        List<Refund> found =
                refundRepository.findPageWithStatus(statuses(needsPerson), Pages.before(cursor), Pages.LIMIT);
        People people = People.find(userRepository, userIdsIn(found));
        return Pages.answer(found, Refund::getId, refund -> item(refund, people, true));
    }

    static Stream<UUID> actorsOf(Refund refund) {
        return Stream.of(refund.getRequestedBy(), refund.getSettledBy())
                .filter(Objects::nonNull)
                .map(User::getId);
    }

    /** @param forOwner with the names that things have at the payment provider */
    static AdminRefundDetails details(Refund refund, People people, boolean forOwner) {
        User requestedBy = refund.getRequestedBy();
        String error = refund.getLastError();
        return new AdminRefundDetails(
                refund.getId(),
                refund.getKind(),
                refund.getStatus(),
                nextStep(refund),
                new Money(refund.getAmount(), refund.getCurrency()),
                refund.getStatus() == RefundStatus.NEEDS_PERSON
                        ? new Money(refund.requireLeftToPay(), refund.getCurrency())
                        : null,
                refund.getReason(),
                requestedBy == null ? null : people.actor(requestedBy.getId()),
                refund.getCreatedAt(),
                refund.getFinishedAt(),
                error == null ? null : readable(error, forOwner),
                settlement(refund, people, forOwner));
    }

    /** As docs/failure-recovery.md describes it for each state. */
    private static NextStep nextStep(Refund refund) {
        return switch (refund.getStatus()) {
            case OPEN, PENDING -> NextStep.WAIT;
            case SUCCEEDED -> NextStep.NOTHING;
            case NEEDS_PERSON -> NextStep.SETTLE_BY_HAND;
            // Another refund can have begun or worked since. After a cancelled show the job makes one by itself.
            case REFUSED -> refund.getBooking().hasValidTicket() ? NextStep.CAN_REFUND_AGAIN : NextStep.NOTHING;
        };
    }

    private static @Nullable Settlement settlement(Refund refund, People people, boolean forOwner) {
        User by = refund.getSettledBy();
        if (by == null) {
            return null;
        }
        SettlementMethod how = Objects.requireNonNull(refund.getSettledHow());
        boolean mayRead = forOwner || !how.isAtProvider();
        return new Settlement(
                people.actor(by.getId()),
                Objects.requireNonNull(refund.getSettledAt()),
                how,
                mayRead ? refund.getSettledReference() : null);
    }

    private static String readable(String error, boolean forOwner) {
        String text = InternalTexts.withoutExceptions(error);
        return forOwner ? text : InternalTexts.withoutProviderIds(text);
    }

    private static RefundListItem item(Refund refund, People people, boolean forOwner) {
        Theater theater = refund.getBooking().getShowtime().getScreen().getTheater();
        Payment payment = refund.getPayment();
        return new RefundListItem(
                refund.getBooking().getId(),
                people.customerName(refund.getBooking().getUser().getId()),
                new TheaterName(theater.getId(), theater.getName()),
                details(refund, people, forOwner),
                forOwner
                        ? new AtProvider(
                                payment.getProvider(), payment.getProviderTransactionId(), refund.getProviderRefundId())
                        : null);
    }

    private static List<UUID> userIdsIn(Collection<Refund> refunds) {
        return refunds.stream()
                .flatMap(refund ->
                        Stream.concat(Stream.of(refund.getBooking().getUser().getId()), actorsOf(refund)))
                .toList();
    }

    private static int groupOf(Refund refund) {
        return refund.isInProgress() || refund.getStatus() == RefundStatus.NEEDS_PERSON
                ? RefundCursor.UNFINISHED
                : RefundCursor.FINISHED;
    }

    private static Set<RefundStatus> statuses(@Nullable Boolean needsPerson) {
        if (needsPerson == null) {
            return EnumSet.allOf(RefundStatus.class);
        }
        Set<RefundStatus> person = EnumSet.of(RefundStatus.NEEDS_PERSON);
        return needsPerson ? person : EnumSet.complementOf(EnumSet.copyOf(person));
    }
}
