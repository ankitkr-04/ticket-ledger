package com.ticketledger.api.cinema;

import java.util.UUID;

import jakarta.validation.Valid;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.api.rights.OwnerRightsApi;
import com.ticketledger.config.web.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.cinema.CreateMovieRequest;
import com.ticketledger.dto.cinema.MovieResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.security.AuthenticatedUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Admin")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.ADMIN_MOVIE_PATH)
public interface AdminMovieApi {

    @Operation(
            summary = "Find movies",
            description = "All theatres share one list. Newest first, at most 100 at a time.")
    @GetMapping
    ResponseEntity<ListResponse<MovieResponse>> findMovies(
            @Parameter(description = "A part of the title, in upper or lower case. Missing: all movies.")
                    @RequestParam(required = false)
                    @NoControlCharacters
                    @Nullable String title,
            @Parameter(description = OwnerRightsApi.CURSOR) @RequestParam(required = false) @Nullable UUID cursor);

    @Operation(
            summary = "Add a movie",
            description =
                    "For all theatres. Look first whether it is there already. Only the owner can change it later.")
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping
    ResponseEntity<MovieResponse> createMovie(
            @Valid @RequestBody CreateMovieRequest request, @Parameter(hidden = true) AuthenticatedUser currentUser);
}
