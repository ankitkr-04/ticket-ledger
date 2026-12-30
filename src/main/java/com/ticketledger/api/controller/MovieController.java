package com.ticketledger.api.controller;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.MovieApi;
import com.ticketledger.dto.ListResponse;
import com.ticketledger.dto.PublicMovieResponse;
import com.ticketledger.service.cinema.PublicCinemaService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class MovieController implements MovieApi {

    private final PublicCinemaService cinemaService;

    @Override
    public ResponseEntity<ListResponse<PublicMovieResponse>> listMovies(
            @Nullable String city, @Nullable String title, @Nullable UUID cursor) {
        return ResponseEntity.ok(cinemaService.movies(city, title, cursor));
    }

    @Override
    public ResponseEntity<PublicMovieResponse> getMovie(UUID movieId) {
        return ResponseEntity.ok(cinemaService.movie(movieId));
    }
}
