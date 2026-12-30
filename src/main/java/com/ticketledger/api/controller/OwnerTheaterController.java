package com.ticketledger.api.controller;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.OwnerTheaterApi;
import com.ticketledger.dto.ChangeTheaterRequest;
import com.ticketledger.dto.CreateTheaterRequest;
import com.ticketledger.dto.ListResponse;
import com.ticketledger.dto.TheaterResponse;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.cinema.TheaterService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class OwnerTheaterController implements OwnerTheaterApi {

    private final TheaterService theaterService;

    @Override
    public ResponseEntity<TheaterResponse> createTheater(
            CreateTheaterRequest request, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.status(HttpStatus.CREATED).body(theaterService.create(request, currentUser.getId()));
    }

    @Override
    public ResponseEntity<ListResponse<TheaterResponse>> listTheaters(@Nullable UUID cursor) {
        return ResponseEntity.ok(theaterService.listAll(cursor));
    }

    @Override
    public ResponseEntity<TheaterResponse> changeTheater(
            UUID theaterId, ChangeTheaterRequest request, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(theaterService.change(theaterId, request, currentUser.getId()));
    }

    @Override
    public ResponseEntity<Void> deleteTheater(UUID theaterId, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        theaterService.hide(theaterId, currentUser.getId());
        return ResponseEntity.noContent().build();
    }
}
