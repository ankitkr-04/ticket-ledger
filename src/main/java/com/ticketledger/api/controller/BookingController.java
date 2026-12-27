package com.ticketledger.api.controller;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import com.ticketledger.api.BookingApi;
import com.ticketledger.dto.ApiResponse;
import com.ticketledger.dto.BookingResponse;
import com.ticketledger.dto.CreateBookingRequest;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.booking.BookingCreationService;
import com.ticketledger.service.context.BookingRequestContext;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class BookingController implements BookingApi {

    private final BookingCreationService bookingCreationService;
    private final BookingRequestContext requestContext;

    @Override
    public ResponseEntity<ApiResponse<BookingResponse>> createBooking(
            CreateBookingRequest request, UUID idempotencyKey, @AuthenticationPrincipal AuthenticatedUser currentUser) {

        BookingResponse booking = bookingCreationService.createBooking(request, currentUser.getId(), idempotencyKey);

        return new ResponseEntity<>(ApiResponse.success(booking, requestContext.getRequestId()), HttpStatus.CREATED);
    }
}
