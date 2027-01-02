package com.ticketledger.api.show;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.ticketledger.api.cinema.AdminTheaterApi;
import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.web.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.show.CancelShowtimeRequest;
import com.ticketledger.dto.show.CancelledShowtimeResponse;
import com.ticketledger.dto.show.ChangeBlockedSeatsRequest;
import com.ticketledger.dto.show.ChangeShowtimePricesRequest;
import com.ticketledger.dto.show.ChangeShowtimeRequest;
import com.ticketledger.dto.show.ShowtimeDetailsResponse;
import com.ticketledger.dto.show.ShowtimeResponse;
import com.ticketledger.dto.show.ShowtimeStatusResponse;
import com.ticketledger.dto.show.UpdateShowtimeStatusRequest;
import com.ticketledger.exception.ErrorCode;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Admin")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.ADMIN_SHOWTIME_PATH)
public interface AdminShowtimeApi {

    String NO_ACCESS = "the showtime is unknown, or in a theatre where you have no access";

    String LOCKED = "the showtime stayed locked through four tries, 13 to 25 seconds; try again";

    @Operation(
            summary = "Start or pause the sale of a showtime",
            description =
                    "ACTIVE puts a draft on sale, or a paused showtime again, and needs no reason. PAUSED stops the sale, "
                            + "releases seats that are only held, and needs a reason. A repeat with the same key returns "
                            + "the first answer.")
    @ApiError(value = ErrorCode.SHOWTIME_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.SHOWTIME_ALREADY_CANCELLED, when = "a cancelled showtime should be paused")
    @ApiError(value = ErrorCode.SHOWTIME_HAS_SOLD_TICKETS, when = "tickets were sold, or a refund is not finished")
    @ApiError(value = ErrorCode.SHOWTIME_ALREADY_PAUSED, when = "it is paused already")
    @ApiError(value = ErrorCode.IDEMPOTENCY_CONFLICT, when = "the key was used for a different request")
    @ApiError(value = ErrorCode.SHOWTIME_CLOSED, when = "a draft should be paused")
    @ApiError(value = ErrorCode.SHOWTIME_NOT_DRAFT, when = "it is on sale already, or was cancelled")
    @ApiError(value = ErrorCode.SHOWTIME_STARTED, when = "it should go on sale after its start")
    @ApiError(value = ErrorCode.PRICE_MISSING, when = "a seat type has no price; context names it with its ID")
    @ApiError(value = ErrorCode.INVALID_STATUS_TRANSITION, when = "the status DRAFT or CANCELLED was asked for")
    @ApiError(value = ErrorCode.CONCURRENCY_FAILURE, when = LOCKED)
    @PatchMapping("/{showtimeId}/status")
    ResponseEntity<ShowtimeStatusResponse> updateShowtimeStatus(
            @PathVariable UUID showtimeId,
            @Valid @RequestBody UpdateShowtimeStatusRequest request,
            @Parameter(description = "Choose a new UUID for each change and repeat it when you retry.")
                    @RequestHeader(RouteConstant.IDEMPOTENCY_KEY_HEADER)
                    UUID idempotencyKey);

    @Operation(
            summary = "Cancel a showtime",
            description = "For good, on sale or paused, until its end. Customers read a sentence of ours about the "
                    + "reason in their mail, never the note. All of them get the full amount back: a job ends the "
                    + "bookings one by one, also held ones, and the answer does not wait for it. The screen is free for "
                    + "another showtime. Needs a code of the authenticator app from the last minutes. A repeat with the "
                    + "same key returns the first answer.")
    @ApiError(value = ErrorCode.SHOWTIME_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.SHOWTIME_ALREADY_CANCELLED, when = "it is cancelled already")
    @ApiError(value = ErrorCode.SHOWTIME_IS_OVER, when = "it has ended; refund single bookings instead")
    @ApiError(value = ErrorCode.SHOWTIME_CLOSED, when = "it is a draft; delete it instead")
    @ApiError(value = ErrorCode.IDEMPOTENCY_CONFLICT, when = "the key was used for a different request")
    @ApiError(value = ErrorCode.CONCURRENCY_FAILURE, when = LOCKED)
    @PostMapping("/{showtimeId}/cancel")
    ResponseEntity<CancelledShowtimeResponse> cancelShowtime(
            @PathVariable UUID showtimeId,
            @Valid @RequestBody CancelShowtimeRequest request,
            @Parameter(description = "Choose a new UUID and repeat it when you retry.")
                    @RequestHeader(RouteConstant.IDEMPOTENCY_KEY_HEADER)
                    UUID idempotencyKey);

    @Operation(
            summary = "Read a showtime",
            description = "With prices, and with the state of each seat in the shape of the seat plan.")
    @ApiError(value = ErrorCode.SHOWTIME_NOT_FOUND, when = NO_ACCESS)
    @GetMapping("/{showtimeId}")
    ResponseEntity<ShowtimeDetailsResponse> getShowtime(@PathVariable UUID showtimeId);

    @Operation(
            summary = "Change a showtime",
            description =
                    "Movie, start, language and format, only while nobody has booked; holdMinutes alone also later. A "
                            + "missing field stays as it is. "
                            + "A new start or movie gives a new end. The prices of the showtime stay as they are, also if the "
                            + "price list says something else for the new day: look at them. For another screen, delete it and "
                            + "create a new one.")
    @ApiError(value = ErrorCode.SHOWTIME_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.SHOWTIME_ALREADY_CANCELLED, when = "it is cancelled")
    @ApiError(value = ErrorCode.MOVIE_NOT_FOUND, when = "the new movie is unknown")
    @ApiError(value = ErrorCode.VERSION_OUTDATED, when = AdminTheaterApi.OUTDATED)
    @ApiError(value = ErrorCode.SHOWTIME_HAS_BOOKINGS, when = "somebody has booked, also if the hold has ended since")
    @ApiError(value = ErrorCode.SHOWTIME_STARTED, when = "it has begun")
    @ApiError(value = ErrorCode.INVALID_REQUEST, when = "holdMinutes is not possible; errors names the limits")
    @ApiError(value = ErrorCode.INVALID_START_TIME, when = "the new start is in the past or more than a year ahead")
    @ApiError(value = ErrorCode.SHOWTIMES_OVERLAP, when = "the screen is not free then")
    @PatchMapping("/{showtimeId}")
    ResponseEntity<ShowtimeResponse> changeShowtime(
            @PathVariable UUID showtimeId, @Valid @RequestBody ChangeShowtimeRequest request);

    @Operation(summary = "Delete a showtime", description = "Only while nobody has booked. The screen is free again.")
    @ApiError(value = ErrorCode.SHOWTIME_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.SHOWTIME_ALREADY_CANCELLED, when = "it is cancelled")
    @ApiError(value = ErrorCode.SHOWTIME_HAS_BOOKINGS, when = "somebody has booked, also if the hold has ended since")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/{showtimeId}")
    ResponseEntity<Void> deleteShowtime(@PathVariable UUID showtimeId);

    @Operation(
            summary = "Save the prices of a showtime",
            description = "One price for each seat type of this showtime. Possible on sale too: new holds get the new "
                    + "price, bookings that exist keep theirs. If something is wrong, context names the entries: missing, "
                    + "unknownId, twice, priceNotAllowed.")
    @ApiError(value = ErrorCode.SHOWTIME_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.SHOWTIME_ALREADY_CANCELLED, when = "it is cancelled")
    @ApiError(value = ErrorCode.VERSION_OUTDATED, when = AdminTheaterApi.OUTDATED)
    @ApiError(
            value = ErrorCode.INVALID_PRICES,
            when = "a seat type is missing, twice or not in this showtime, or a price is not possible")
    @ApiError(value = ErrorCode.CONCURRENCY_FAILURE, when = LOCKED)
    @PutMapping("/{showtimeId}/prices")
    ResponseEntity<ShowtimeDetailsResponse> changePrices(
            @PathVariable UUID showtimeId, @Valid @RequestBody ChangeShowtimePricesRequest request);

    @Operation(
            summary = "Save the blocked seats of a showtime",
            description = "The whole list of seats that are not for sale. A blocked seat that is not in it is on sale "
                    + "again.")
    @ApiError(value = ErrorCode.SHOWTIME_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.SHOWTIME_ALREADY_CANCELLED, when = "it is cancelled")
    @ApiError(value = ErrorCode.VERSION_OUTDATED, when = AdminTheaterApi.OUTDATED)
    @ApiError(value = ErrorCode.SEATS_NOT_FOUND, when = "a seat is unknown; context names it")
    @ApiError(value = ErrorCode.SEAT_ALREADY_BOOKED, when = "a seat is held or sold; context names it")
    @PutMapping("/{showtimeId}/blocked-seats")
    ResponseEntity<ShowtimeDetailsResponse> changeBlockedSeats(
            @PathVariable UUID showtimeId, @Valid @RequestBody ChangeBlockedSeatsRequest request);
}
