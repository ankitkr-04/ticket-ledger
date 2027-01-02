package com.ticketledger.service.cinema;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Movie;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.repository.MovieRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.dto.cinema.ChangeMovieRequest;
import com.ticketledger.dto.cinema.CreateMovieRequest;
import com.ticketledger.dto.cinema.MovieResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.rights.AdminAuditLogService;
import com.ticketledger.util.Pages;

import lombok.RequiredArgsConstructor;

/** One list of movies for all cinemas. Every admin can add one, only the owner changes them. */
@Service
@RequiredArgsConstructor
public class MovieService {

    private final MovieRepository movieRepository;
    private final ShowtimeRepository showtimeRepository;
    private final CinemaLocks locks;
    private final AdminAuditLogService auditLog;

    /** @param cursor the last ID of the page before, or null */
    @Transactional(readOnly = true)
    public ListResponse<MovieResponse> search(@Nullable String title, @Nullable UUID cursor) {
        String part = title == null ? "" : title.strip();
        return Pages.answer(
                movieRepository.findPage(part, Pages.before(cursor), Pages.LIMIT),
                Movie::getId,
                MovieResponse::fromEntity);
    }

    @Transactional
    public MovieResponse create(CreateMovieRequest request, UUID actorId) {
        var movie = new Movie();
        movie.setTitle(request.title());
        movie.setDurationMinutes(request.durationMinutes());
        movie.setAgeRating(request.ageRating());
        movie.setDescription(request.description());
        movie.setThumbnailUrl(request.thumbnailUrl());
        movie.setGenre(request.genre());
        movie.setLanguage(request.language());
        return save(movie, AdminLogAction.CREATE_MOVIE, actorId, null);
    }

    @Transactional
    public MovieResponse change(UUID movieId, ChangeMovieRequest request, UUID ownerId) {
        Movie movie = locks.movie(movieId);
        movie.requireVersion(request.version());
        MovieResponse before = MovieResponse.fromEntity(movie);
        if (request.title() != null) {
            movie.setTitle(request.title());
        }
        if (request.durationMinutes() != null) {
            movie.setDurationMinutes(request.durationMinutes());
        }
        if (request.ageRating() != null) {
            movie.setAgeRating(request.ageRating().orElse(null));
        }
        if (request.description() != null) {
            movie.setDescription(request.description().orElse(null));
        }
        if (request.thumbnailUrl() != null) {
            movie.setThumbnailUrl(request.thumbnailUrl().orElse(null));
        }
        if (request.genre() != null) {
            movie.setGenre(request.genre().orElse(null));
        }
        if (request.language() != null) {
            movie.setLanguage(request.language().orElse(null));
        }
        return save(movie, AdminLogAction.CHANGE_MOVIE, ownerId, before);
    }

    @Transactional
    public void hide(UUID movieId, UUID ownerId) {
        Movie movie = locks.movie(movieId);
        if (showtimeRepository.existsComingWithMovie(movieId, Instant.now())) {
            throw new ApplicationException(ErrorCode.HAS_COMING_SHOWS);
        }
        auditLog.logMovieChange(AdminLogAction.DELETE_MOVIE, movie, ownerId, MovieResponse.fromEntity(movie), null);
        movie.hide();
    }

    private MovieResponse save(Movie movie, AdminLogAction action, UUID actorId, @Nullable MovieResponse before) {
        Movie saved = movieRepository.saveAndFlush(movie);
        MovieResponse after = MovieResponse.fromEntity(saved);
        auditLog.logMovieChange(action, saved, actorId, before, after);
        return after;
    }
}
