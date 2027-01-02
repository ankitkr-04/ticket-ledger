package com.ticketledger.api.cinema;

import java.util.UUID;

import jakarta.validation.Valid;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.api.rights.OwnerRightsApi;
import com.ticketledger.config.web.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.cinema.ChangeTheaterRequest;
import com.ticketledger.dto.cinema.CreateTheaterRequest;
import com.ticketledger.dto.cinema.TheaterResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Owner")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.OWNER_THEATER_PATH)
public interface OwnerTheaterApi {

    @Operation(
            summary = "Create a theatre",
            description = "Gives nobody rights there. Give them to an admin or to yourself with "
                    + "PUT /owner/theaters/{theaterId}/admins/{userId}.")
    @ApiError(value = ErrorCode.NAME_TAKEN, when = "the city already has a theatre with this name")
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping
    ResponseEntity<TheaterResponse> createTheater(
            @Valid @RequestBody CreateTheaterRequest request, @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(summary = "List all theatres", description = "Newest first, at most 100 at a time.")
    @GetMapping
    ResponseEntity<ListResponse<TheaterResponse>> listTheaters(
            @Parameter(description = OwnerRightsApi.CURSOR) @RequestParam(required = false) @Nullable UUID cursor);

    @Operation(
            summary = "Change a theatre",
            description =
                    "Name, city, address and time zone. A missing field stays as it is; \"address\": null removes "
                            + "the address.")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = "the theatre is unknown")
    @ApiError(value = ErrorCode.VERSION_OUTDATED, when = "somebody has changed it since you read it")
    @ApiError(value = ErrorCode.NAME_TAKEN, when = "the city already has a theatre with this name")
    @PatchMapping("/{theaterId}")
    ResponseEntity<TheaterResponse> changeTheater(
            @PathVariable UUID theaterId,
            @Valid @RequestBody ChangeTheaterRequest request,
            @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Delete a theatre",
            description = "Nobody finds it any more, and its drafts are deleted too. Old bookings stay, and its admins "
                    + "can still refund them.")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = "the theatre is unknown")
    @ApiError(value = ErrorCode.HAS_COMING_SHOWS, when = "a show that is on sale or paused is not over yet")
    @ApiError(value = ErrorCode.HAS_OPEN_REFUNDS, when = "customers still wait for their money")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/{theaterId}")
    ResponseEntity<Void> deleteTheater(
            @PathVariable UUID theaterId, @Parameter(hidden = true) AuthenticatedUser currentUser);
}
