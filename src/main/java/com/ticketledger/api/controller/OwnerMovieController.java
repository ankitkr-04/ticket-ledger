package com.ticketledger.api.controller;

import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.OwnerMovieApi;
import com.ticketledger.dto.ChangeMovieRequest;
import com.ticketledger.dto.MovieResponse;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.cinema.MovieService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class OwnerMovieController implements OwnerMovieApi {

    private final MovieService movieService;

    @Override
    public ResponseEntity<MovieResponse> changeMovie(
            UUID movieId, ChangeMovieRequest request, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(movieService.change(movieId, request, currentUser.getId()));
    }

    @Override
    public ResponseEntity<Void> deleteMovie(UUID movieId, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        movieService.hide(movieId, currentUser.getId());
        return ResponseEntity.noContent().build();
    }
}
