package com.ticketledger.api.controller;

import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import com.ticketledger.api.BookingApi;
import com.ticketledger.dto.BookingResponse;
import com.ticketledger.dto.CreateBookingRequest;
import com.ticketledger.dto.PaymentResponse;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.booking.BookingCreationService;
import com.ticketledger.service.booking.BookingQueryService;
import com.ticketledger.service.booking.PaymentOpeningService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class BookingController implements BookingApi {

    private final BookingCreationService bookingCreationService;
    private final BookingQueryService bookingQueryService;
    private final PaymentOpeningService paymentOpeningService;

    @Override
    public ResponseEntity<BookingResponse> createBooking(
            CreateBookingRequest request, UUID idempotencyKey, @AuthenticationPrincipal AuthenticatedUser currentUser) {

        BookingResponse booking = bookingCreationService.createBooking(request, currentUser.getId(), idempotencyKey);

        return new ResponseEntity<>(booking, HttpStatus.CREATED);
    }

    @Override
    public ResponseEntity<BookingResponse> getBooking(
            UUID bookingId, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(bookingQueryService.find(bookingId, currentUser.getId()));
    }

    @Override
    public ResponseEntity<PaymentResponse> openPayment(
            UUID bookingId, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(paymentOpeningService.open(bookingId, currentUser.getId()));
    }
}
