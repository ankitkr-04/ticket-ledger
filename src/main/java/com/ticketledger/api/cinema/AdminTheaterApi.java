package com.ticketledger.api.cinema;

import java.time.Instant;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.api.rights.OwnerRightsApi;
import com.ticketledger.config.web.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.booking.CheckInRequest;
import com.ticketledger.dto.booking.CheckInResponse;
import com.ticketledger.dto.cinema.ChangePriceListRequest;
import com.ticketledger.dto.cinema.ChangeSeatTypeRequest;
import com.ticketledger.dto.cinema.ChangeTheaterRulesRequest;
import com.ticketledger.dto.cinema.CreateScreenRequest;
import com.ticketledger.dto.cinema.CreateSeatTypeRequest;
import com.ticketledger.dto.cinema.PriceListResponse;
import com.ticketledger.dto.cinema.ScreenResponse;
import com.ticketledger.dto.cinema.SeatTypeResponse;
import com.ticketledger.dto.cinema.TheaterResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.show.ShowtimeResponse;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Admin")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.ADMIN_THEATER_PATH)
public interface AdminTheaterApi {

    String NO_ACCESS = "the theatre is unknown, or you have no access to it";
    String OUTDATED = "somebody has changed it since you read it";

    @Operation(summary = "List your theatres", description = "Newest first, at most 100 at a time.")
    @GetMapping
    ResponseEntity<ListResponse<TheaterResponse>> listTheaters(
            @Parameter(description = OwnerRightsApi.CURSOR) @RequestParam(required = false) @Nullable UUID cursor,
            @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(summary = "Read a theatre")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = NO_ACCESS)
    @GetMapping("/{theaterId}")
    ResponseEntity<TheaterResponse> getTheater(@PathVariable UUID theaterId);

    @Operation(
            summary = "Change the rules of a theatre",
            description = "The break after a show, the most seats of one customer in one show, and until when "
                    + "customers can cancel. A missing field stays as it is; null goes back to the default of the "
                    + "platform. Name and address belong to the owner.")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.VERSION_OUTDATED, when = OUTDATED)
    @PatchMapping("/{theaterId}")
    ResponseEntity<TheaterResponse> changeTheaterRules(
            @PathVariable UUID theaterId, @Valid @RequestBody ChangeTheaterRulesRequest request);

    @Operation(
            summary = "Let somebody in",
            description = "At the door, with the code of a ticket. Each ticket lets one person in, once, from a while "
                    + "before the start until the end of the show. Repeating it answers with ALREADY_CHECKED_IN: if "
                    + "context.checkedInAt is a moment ago, the first answer was lost on its way.")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.TICKET_NOT_FOUND, when = "the code is unknown, or for another theatre")
    @ApiError(
            value = ErrorCode.NO_VALID_TICKET,
            when = "the money goes back or was paid back, or the show is cancelled")
    @ApiError(
            value = ErrorCode.ALREADY_CHECKED_IN,
            when = "somebody has come in with it; context has checkedInAt and seat")
    @ApiError(
            value = ErrorCode.CHECK_IN_CLOSED,
            when = "it is too early, or the show is over; context has opensAt and closesAt")
    @ApiError(value = ErrorCode.CONCURRENCY_FAILURE, when = "the booking stayed locked too long; try again")
    @PostMapping("/{theaterId}/check-ins")
    ResponseEntity<CheckInResponse> checkIn(@PathVariable UUID theaterId, @Valid @RequestBody CheckInRequest request);

    @Operation(summary = "List the screens of a theatre", description = "Newest first, at most 100 at a time.")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = NO_ACCESS)
    @GetMapping("/{theaterId}/screens")
    ResponseEntity<ListResponse<ScreenResponse>> listScreens(
            @PathVariable UUID theaterId,
            @Parameter(description = OwnerRightsApi.CURSOR) @RequestParam(required = false) @Nullable UUID cursor);

    @Operation(summary = "Create a screen", description = "Without seats. Save its seat plan next.")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.NAME_TAKEN, when = "the theatre already has a screen with this name")
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping("/{theaterId}/screens")
    ResponseEntity<ScreenResponse> createScreen(
            @PathVariable UUID theaterId, @Valid @RequestBody CreateScreenRequest request);

    @Operation(
            summary = "List the seat types of a theatre",
            description = "For example Premium and Regular. Newest first, at most 100 at a time.")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = NO_ACCESS)
    @GetMapping("/{theaterId}/seat-types")
    ResponseEntity<ListResponse<SeatTypeResponse>> listSeatTypes(
            @PathVariable UUID theaterId,
            @Parameter(description = OwnerRightsApi.CURSOR) @RequestParam(required = false) @Nullable UUID cursor);

    @Operation(summary = "Create a seat type")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.NAME_TAKEN, when = "the theatre already has a seat type with this name")
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping("/{theaterId}/seat-types")
    ResponseEntity<SeatTypeResponse> createSeatType(
            @PathVariable UUID theaterId, @Valid @RequestBody CreateSeatTypeRequest request);

    @Operation(
            summary = "Rename a seat type",
            description = "Shows and bookings that exist have the new name too. A missing name stays as it is.")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.SEAT_TYPE_NOT_FOUND, when = "this theatre has no such seat type")
    @ApiError(value = ErrorCode.VERSION_OUTDATED, when = OUTDATED)
    @ApiError(value = ErrorCode.NAME_TAKEN, when = "the theatre already has a seat type with this name")
    @PatchMapping("/{theaterId}/seat-types/{seatTypeId}")
    ResponseEntity<SeatTypeResponse> changeSeatType(
            @PathVariable UUID theaterId,
            @PathVariable UUID seatTypeId,
            @Valid @RequestBody ChangeSeatTypeRequest request);

    @Operation(
            summary = "Delete a seat type",
            description =
                    "Shows and bookings that exist keep it. Take it out of the seat plans and the price list first.")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.SEAT_TYPE_NOT_FOUND, when = "this theatre has no such seat type")
    @ApiError(value = ErrorCode.SEAT_TYPE_IN_USE, when = "a seat plan or a line of the price list has it")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/{theaterId}/seat-types/{seatTypeId}")
    ResponseEntity<Void> deleteSeatType(@PathVariable UUID theaterId, @PathVariable UUID seatTypeId);

    @Operation(
            summary = "Read the price list of a theatre",
            description = "What a seat of each type costs. A line can be for one movie, one screen or some weekdays; a "
                    + "missing field means all.")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = NO_ACCESS)
    @GetMapping("/{theaterId}/prices")
    ResponseEntity<PriceListResponse> getPrices(@PathVariable UUID theaterId);

    @Operation(
            summary = "Save the price list of a theatre",
            description =
                    "The whole list at once, at most 500 lines. For a new show, each seat type takes the line that "
                            + "fits best: one for the movie beats one for the screen, that beats one for the weekday, and that "
                            + "beats the general one. The show keeps a copy, so a change counts for new shows only. The version "
                            + "is the one of the theatre. If something is wrong, context names the lines: unknownId, sameDay, "
                            + "priceNotAllowed.")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.VERSION_OUTDATED, when = OUTDATED)
    @ApiError(
            value = ErrorCode.INVALID_PRICES,
            when =
                    "a seat type, movie or screen is unknown or deleted, two lines are for the same thing on the same day, "
                            + "a price is not possible, or there are too many lines")
    @PutMapping("/{theaterId}/prices")
    ResponseEntity<PriceListResponse> replacePrices(
            @PathVariable UUID theaterId, @Valid @RequestBody ChangePriceListRequest request);

    @Operation(
            summary = "List the shows of a theatre",
            description =
                    "Drafts and paused ones too, by start time, at most 100 at a time, with the numbers of seats.")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = NO_ACCESS)
    @ApiError(
            value = ErrorCode.API_ERROR,
            when = "from, to or the cursor cannot be read, or is outside of the years 1970 to 9999")
    @GetMapping("/{theaterId}/showtimes")
    ResponseEntity<ListResponse<ShowtimeResponse>> listShowtimes(
            @PathVariable UUID theaterId,
            @Parameter(description = "First start time, for example 2027-01-10T00:00:00Z. Missing: now.")
                    @RequestParam(required = false)
                    @Nullable Instant from,
            @Parameter(description = "Shows that begin before this. Missing: no end.")
                    @RequestParam(required = false)
                    @Nullable Instant to,
            @Parameter(description = OwnerRightsApi.CURSOR) @RequestParam(required = false) @Nullable String cursor);
}
