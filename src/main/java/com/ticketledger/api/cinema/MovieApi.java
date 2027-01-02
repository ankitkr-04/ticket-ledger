package com.ticketledger.api.cinema;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.api.docs.ApiError;
import com.ticketledger.api.rights.OwnerRightsApi;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.cinema.PublicMovieResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.exception.ErrorCode;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Open to everybody, without a token. */
@Tag(name = TheaterApi.TAG)
@RequestMapping(RouteConstant.MOVIE_PATH)
public interface MovieApi {

    @Operation(
            summary = "List the movies that are on",
            description = "Those with a coming show on sale. Newest first, at most 100 at a time.")
    @ApiError(value = ErrorCode.API_ERROR, when = TheaterApi.UNREADABLE)
    @GetMapping
    ResponseEntity<ListResponse<PublicMovieResponse>> listMovies(
            @Parameter(description = TheaterApi.CITY) @RequestParam(required = false) @NoControlCharacters @Nullable String city,
            @Parameter(description = "A part of the title, in upper or lower case. Missing: all of them.")
                    @RequestParam(required = false)
                    @NoControlCharacters
                    @Nullable String title,
            @Parameter(description = OwnerRightsApi.CURSOR) @RequestParam(required = false) @Nullable UUID cursor);

    @Operation(summary = "Read a movie", description = "Also one without a coming show.")
    @ApiError(value = ErrorCode.MOVIE_NOT_FOUND, when = "the movie is unknown or was deleted")
    @GetMapping("/{movieId}")
    ResponseEntity<PublicMovieResponse> getMovie(@PathVariable UUID movieId);
}
