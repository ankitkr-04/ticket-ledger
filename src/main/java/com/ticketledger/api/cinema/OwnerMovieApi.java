package com.ticketledger.api.cinema;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.web.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.cinema.ChangeMovieRequest;
import com.ticketledger.dto.cinema.MovieResponse;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Owner")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.OWNER_MOVIE_PATH)
public interface OwnerMovieApi {

    @Operation(
            summary = "Change a movie",
            description =
                    "Shows that exist keep their end, also if the duration changes. A missing field stays as it is; "
                            + "null removes the age rating, description, picture, genre or language.")
    @ApiError(value = ErrorCode.MOVIE_NOT_FOUND, when = "the movie is unknown")
    @ApiError(value = ErrorCode.VERSION_OUTDATED, when = AdminTheaterApi.OUTDATED)
    @PatchMapping("/{movieId}")
    ResponseEntity<MovieResponse> changeMovie(
            @PathVariable UUID movieId,
            @Valid @RequestBody ChangeMovieRequest request,
            @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(summary = "Delete a movie", description = "Old shows and bookings stay.")
    @ApiError(value = ErrorCode.MOVIE_NOT_FOUND, when = "the movie is unknown")
    @ApiError(value = ErrorCode.HAS_COMING_SHOWS, when = "a show of it is not over yet; drafts count too")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/{movieId}")
    ResponseEntity<Void> deleteMovie(
            @PathVariable UUID movieId, @Parameter(hidden = true) AuthenticatedUser currentUser);
}
