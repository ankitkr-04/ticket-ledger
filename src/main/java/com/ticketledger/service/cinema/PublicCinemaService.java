package com.ticketledger.service.cinema;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Movie;
import com.ticketledger.domain.entity.Theater;
import com.ticketledger.domain.repository.MovieRepository;
import com.ticketledger.domain.repository.TheaterRepository;
import com.ticketledger.dto.cinema.CityResponse;
import com.ticketledger.dto.cinema.PublicMovieResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.show.ShowSummary.TheaterSummary;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.util.Pages;

import lombok.RequiredArgsConstructor;

/** Where a visitor can go and what is on there. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PublicCinemaService {

    private final TheaterRepository theaterRepository;
    private final MovieRepository movieRepository;

    /** @param cursor the last city of the page before, or null */
    public ListResponse<CityResponse> cities(@Nullable String cursor) {
        List<String> found =
                theaterRepository.findCitiesWithShows(cursor == null ? "" : cursor, Instant.now(), Pages.LIMIT);
        return Pages.answerWithCursor(found, city -> city, CityResponse::new);
    }

    public ListResponse<TheaterSummary> theaters(@Nullable String city, @Nullable UUID cursor) {
        return Pages.answer(
                theaterRepository.findPageInCity(filter(city), Pages.before(cursor), Pages.LIMIT),
                Theater::getId,
                TheaterSummary::fromEntity);
    }

    public TheaterSummary theater(UUID theaterId) {
        return theaterRepository
                .findVisible(theaterId)
                .map(TheaterSummary::fromEntity)
                .orElseThrow(
                        () -> new ApplicationException(ErrorCode.THEATER_NOT_FOUND, Map.of("theaterId", theaterId)));
    }

    public ListResponse<PublicMovieResponse> movies(
            @Nullable String city, @Nullable String title, @Nullable UUID cursor) {
        return Pages.answer(
                movieRepository.findPageOnSale(
                        filter(title), filter(city), Instant.now(), Pages.before(cursor), Pages.LIMIT),
                Movie::getId,
                PublicMovieResponse::fromEntity);
    }

    /** Also without a coming show, so that a link to it keeps working. */
    public PublicMovieResponse movie(UUID movieId) {
        return movieRepository
                .findVisible(movieId)
                .map(PublicMovieResponse::fromEntity)
                .orElseThrow(() -> new ApplicationException(ErrorCode.MOVIE_NOT_FOUND, Map.of("movieId", movieId)));
    }

    /** The queries take an empty text for "all". */
    static String filter(@Nullable String text) {
        return text == null ? "" : text.strip();
    }
}
