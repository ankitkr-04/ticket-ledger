package com.ticketledger.dto.booking;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.dto.common.CustomerName;
import com.ticketledger.dto.common.Money;

import io.swagger.v3.oas.annotations.media.Schema;

/** A booking in the list of a show. */
public record BookingListItem(
        UUID bookingId,
        BookingStatus status,
        Instant bookedAt,
        CustomerName customer,

        @Schema(description = "Also those that the booking has lost since", example = "[\"F2\", \"F12\"]")
        List<String> seats,

        Money total,
        PaymentStatus paymentStatus) {}
