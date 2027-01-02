package com.ticketledger.api.cinema;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.api.docs.ApiError;
import com.ticketledger.api.rights.OwnerRightsApi;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.cinema.CityResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.show.ShowSummary.TheaterSummary;
import com.ticketledger.exception.ErrorCode;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Open to everybody, without a token. */
@Tag(name = TheaterApi.TAG)
public interface TheaterApi {

    String TAG = "Shows";
    String CITY = "In upper or lower case. Missing: all cities.";
    String UNREADABLE = "a filter or the cursor cannot be read";

    @Operation(
            summary = "List the cities",
            description = "Those where a coming show is on sale, by name, at most 100 at a time.")
    @ApiError(value = ErrorCode.API_ERROR, when = UNREADABLE)
    @GetMapping(RouteConstant.CITY_PATH)
    ResponseEntity<ListResponse<CityResponse>> listCities(
            @Parameter(description = OwnerRightsApi.CURSOR)
                    @RequestParam(required = false)
                    @NoControlCharacters
                    @Nullable String cursor);

    @Operation(
            summary = "List the theatres",
            description = "Also those without a coming show. Newest first, at most 100 at a time.")
    @ApiError(value = ErrorCode.API_ERROR, when = UNREADABLE)
    @GetMapping(RouteConstant.THEATER_PATH)
    ResponseEntity<ListResponse<TheaterSummary>> listPublicTheaters(
            @Parameter(description = CITY) @RequestParam(required = false) @NoControlCharacters @Nullable String city,
            @Parameter(description = OwnerRightsApi.CURSOR) @RequestParam(required = false) @Nullable UUID cursor);

    @Operation(summary = "Read a theatre as a customer")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = "the theatre is unknown or closed for good")
    @GetMapping(RouteConstant.THEATER_PATH + "/{theaterId}")
    ResponseEntity<TheaterSummary> getPublicTheater(@PathVariable UUID theaterId);
}
