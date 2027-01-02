package com.ticketledger.api.show;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.api.cinema.TheaterApi;
import com.ticketledger.api.docs.ApiError;
import com.ticketledger.api.rights.OwnerRightsApi;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.show.PublicShowtimeResponse;
import com.ticketledger.dto.show.SeatMapResponse;
import com.ticketledger.dto.show.ShowOnSaleResponse;
import com.ticketledger.dto.show.TakenSeatsResponse;
import com.ticketledger.exception.ErrorCode;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Open to everybody, without a token. */
@Tag(name = TheaterApi.TAG)
@RequestMapping(RouteConstant.SHOWTIME_PATH)
public interface ShowtimeApi {

    String NOT_PUBLIC = "the showtime is unknown or not announced";

    @Operation(
            summary = "Find shows",
            description = "Coming ones that are on sale, by start time, at most 100 at a time. Name at least a movie, "
                    + "a theatre or a city.")
    @ApiError(value = ErrorCode.MISSING_REQUEST_PARAMETER, when = "movieId, theaterId and city are all missing")
    @ApiError(
            value = ErrorCode.API_ERROR,
            when = "a filter or the cursor cannot be read, or a time is outside of the years 1970 to 9999")
    @GetMapping
    ResponseEntity<ListResponse<ShowOnSaleResponse>> findShows(
            @RequestParam(required = false) @Nullable UUID movieId,
            @RequestParam(required = false) @Nullable UUID theaterId,
            @Parameter(description = TheaterApi.CITY) @RequestParam(required = false) @NoControlCharacters @Nullable String city,
            @Parameter(
                            description = "First start time, for example 2027-01-10T00:00:00Z. Missing or in the past: "
                                    + "now.")
                    @RequestParam(required = false)
                    @Nullable Instant from,
            @Parameter(description = "Shows that begin before this. Missing: no end.")
                    @RequestParam(required = false)
                    @Nullable Instant to,
            @Parameter(description = OwnerRightsApi.CURSOR) @RequestParam(required = false) @Nullable String cursor);

    @Operation(
            summary = "Read a show",
            description = "Also one that is paused, cancelled or has begun; onSale is false then.")
    @ApiError(value = ErrorCode.SHOWTIME_NOT_FOUND, when = NOT_PUBLIC)
    @GetMapping("/{showtimeId}")
    ResponseEntity<PublicShowtimeResponse> getShow(@PathVariable UUID showtimeId);

    @Operation(
            summary = "Read the seat map of a show",
            description = "All seats with their place in the room and their price, but not which ones are taken. It "
                    + "hardly ever changes: read it once and send its ETag as If-None-Match later. The answer is 304 "
                    + "without a body if nothing has changed.")
    @ApiError(value = ErrorCode.SHOWTIME_NOT_FOUND, when = NOT_PUBLIC)
    @GetMapping("/{showtimeId}/seats")
    ResponseEntity<SeatMapResponse> getSeatMap(@PathVariable UUID showtimeId);

    @Operation(
            summary = "Read which seats are taken",
            description = "Names as in the seat map. Ask again after pollAfterMs while people look at the map, with "
                    + "the ETag as If-None-Match: the answer is 304 without a body if nothing has changed. A seat that "
                    + "is not named here can still be gone when you book it.")
    @ApiError(value = ErrorCode.SHOWTIME_NOT_FOUND, when = NOT_PUBLIC)
    @GetMapping("/{showtimeId}/seats/taken")
    ResponseEntity<TakenSeatsResponse> getTakenSeats(@PathVariable UUID showtimeId);
}
