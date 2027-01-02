package com.ticketledger.dto.booking;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.domain.base.PlacedSeat;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.BookingSeat;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Refund;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.enums.RefundStatus;
import com.ticketledger.dto.common.Money;
import com.ticketledger.dto.show.ShowSummary;

import io.swagger.v3.oas.annotations.media.Schema;

/** Fields without a value are left out. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record BookingResponse(
        UUID bookingId,
        BookingStatus status,

        @Schema(description = "End of the hold. It never moves.") @Nullable Instant expiresAt,

        @Schema(
                description =
                        "Until then you can cancel the ticket and get all your money back. While you hold the seats: "
                                + "until then you could cancel after paying. Left out if this is not possible any more.")
        @Nullable Instant cancellableUntil,

        @Nullable Instant confirmedAt,
        @Nullable Instant cancelledAt,
        ShowSummary show,
        List<SeatDetails> seats,
        Money total,
        PaymentDetails payment,

        @Schema(description = "Only if you get money back instead of the ticket") @Nullable RefundDetails refund) {

    /**
     * @param payment the one that we opened, with its booking and all that a customer sees of the show
     * @param refund neither a refused one nor one of a second charge
     * @param cancellableUntil the last moment for this show, also if it is over or the booking is no ticket
     */
    public static BookingResponse of(
            Payment payment, Collection<BookingSeat> seats, @Nullable Refund refund, Instant cancellableUntil) {
        Booking booking = payment.getBooking();
        String currency = payment.getCurrency();
        return new BookingResponse(
                booking.getId(),
                booking.getStatus(),
                booking.getLockedUntil(),
                isCancellable(booking, seats) && !cancellableUntil.isBefore(Instant.now()) ? cancellableUntil : null,
                booking.getConfirmedAt(),
                booking.getCancelledAt(),
                ShowSummary.fromEntity(booking.getShowtime()),
                seats.stream()
                        .sorted(Comparator.comparing(BookingSeat::getSeat, PlacedSeat.BY_NAME))
                        .map(seat -> new SeatDetails(
                                seat.getSeat().getName(),
                                seat.getSeat().getSeatType().getName(),
                                new Money(seat.getPriceAtBooking(), currency)))
                        .toList(),
                new Money(payment.getAmount(), currency),
                new PaymentDetails(
                        payment.getId(),
                        payment.getProvider(),
                        payment.getStatus(),
                        payment.getMethod(),
                        payment.getProviderCapturedAt()),
                refund == null ? null : RefundDetails.fromEntity(refund));
    }

    private static boolean isCancellable(Booking booking, Collection<BookingSeat> seats) {
        boolean isTicketOrHold =
                booking.getStatus() == BookingStatus.CONFIRMED || booking.getStatus() == BookingStatus.HELD;
        return isTicketOrHold
                && !booking.getShowtime().isCancelled()
                && seats.stream().allMatch(seat -> seat.getCheckedInAt() == null);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PaymentDetails(
            UUID paymentId,
            PaymentProvider provider,
            PaymentStatus status,
            @Nullable String method,
            @Nullable Instant capturedAt) {}

    /** Says less than an admin sees: the customer can only wait, also while a person of ours looks at it. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RefundDetails(
            Money amount,

            @Schema(
                    description =
                            "PAID_BACK: you have the money back, whoever has paid it. Your bank can need some days more to show "
                                    + "it.")
            RefundState status,

            @Nullable Instant paidBackAt) {

        static RefundDetails fromEntity(Refund refund) {
            boolean isPaidBack = refund.getStatus() == RefundStatus.SUCCEEDED;
            return new RefundDetails(
                    new Money(refund.getAmount(), refund.getCurrency()),
                    isPaidBack ? RefundState.PAID_BACK : RefundState.RUNNING,
                    isPaidBack ? refund.getFinishedAt() : null);
        }
    }

    public enum RefundState {
        RUNNING,
        PAID_BACK
    }
}
