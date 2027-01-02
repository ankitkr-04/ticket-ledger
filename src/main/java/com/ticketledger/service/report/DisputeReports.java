package com.ticketledger.service.report;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Dispute;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.enums.DisputeStatus;
import com.ticketledger.domain.repository.DisputeRepository;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.common.Money;
import com.ticketledger.dto.payment.DisputeListItem;
import com.ticketledger.dto.payment.DisputeListItem.AtProvider;
import com.ticketledger.util.Pages;

import lombok.RequiredArgsConstructor;

/** Disputes for the owner. Only reads. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DisputeReports {

    private final DisputeRepository disputeRepository;

    /**
     * Of all cinemas, the newest first.
     *
     * @param open null for all
     */
    public ListResponse<DisputeListItem> ofPlatform(@Nullable Boolean open, @Nullable UUID cursor) {
        List<DisputeStatus> statuses = Stream.of(DisputeStatus.values())
                .filter(status -> open == null || status.isOpen() == open)
                .toList();
        List<Dispute> found = disputeRepository.findPageWithStatus(statuses, Pages.before(cursor), Pages.LIMIT);
        return Pages.answer(found, Dispute::getId, DisputeReports::item);
    }

    private static DisputeListItem item(Dispute dispute) {
        Payment payment = dispute.getPayment();
        return new DisputeListItem(
                dispute.getId(),
                payment == null ? null : payment.getBooking().getId(),
                dispute.getStatus(),
                new Money(dispute.getAmount(), dispute.getCurrency()),
                dispute.getReason(),
                dispute.getRespondBy(),
                dispute.getReportedAt(),
                dispute.getClosedAt(),
                new AtProvider(
                        dispute.getProvider(),
                        dispute.getProviderDisputeId(),
                        payment == null ? null : payment.getProviderTransactionId(),
                        dispute.getProviderStatus()));
    }
}
