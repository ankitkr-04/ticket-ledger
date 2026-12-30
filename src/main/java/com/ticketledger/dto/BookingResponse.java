package com.ticketledger.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.BookingSeat;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.PaymentStatus;

/** Fields without a value are left out. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record BookingResponse(
        UUID bookingId,
        BookingStatus status,
        @Nullable Instant expiresAt,
        @Nullable Instant confirmedAt,
        @Nullable Instant cancelledAt,
        List<SeatDetails> seats,
        Money total,
        PaymentDetails payment) {

    public static BookingResponse fromEntity(Booking booking, List<BookingSeat> bookingSeats, Payment payment) {
        String currency = payment.getCurrency();
        List<SeatDetails> seats = bookingSeats.stream()
                .map(bookingSeat -> new SeatDetails(
                        bookingSeat.getSeat().getId(),
                        bookingSeat.getSeat().getSeatRow(),
                        String.valueOf(bookingSeat.getSeat().getSeatNumber()),
                        bookingSeat.getSeat().getSeatType().getName(),
                        new Money(bookingSeat.getPriceAtBooking(), currency)))
                .toList();

        return new BookingResponse(
                booking.getId(),
                booking.getStatus(),
                booking.getLockedUntil(),
                booking.getConfirmedAt(),
                booking.getCancelledAt(),
                seats,
                new Money(payment.getAmount(), currency),
                new PaymentDetails(
                        payment.getId(),
                        payment.getProvider(),
                        payment.getStatus(),
                        payment.getMethod(),
                        payment.getProviderCapturedAt()));
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PaymentDetails(
            UUID paymentId,
            PaymentProvider provider,
            PaymentStatus status,
            @Nullable String method,
            @Nullable Instant capturedAt) {}
}
