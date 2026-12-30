package com.ticketledger.api.controller;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.AdminMovieApi;
import com.ticketledger.dto.CreateMovieRequest;
import com.ticketledger.dto.ListResponse;
import com.ticketledger.dto.MovieResponse;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.cinema.MovieService;

import lombok.RequiredArgsConstructor;

/** Without a check for a theatre: movies belong to all of them. */
@RestController
@RequiredArgsConstructor
public class AdminMovieController implements AdminMovieApi {

    private final MovieService movieService;

    @Override
    public ResponseEntity<ListResponse<MovieResponse>> findMovies(@Nullable String title, @Nullable UUID cursor) {
        return ResponseEntity.ok(movieService.search(title, cursor));
    }

    @Override
    public ResponseEntity<MovieResponse> createMovie(
            CreateMovieRequest request, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.status(HttpStatus.CREATED).body(movieService.create(request, currentUser.getId()));
    }
}
