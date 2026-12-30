package com.ticketledger.api.controller;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.TheaterApi;
import com.ticketledger.dto.CityResponse;
import com.ticketledger.dto.ListResponse;
import com.ticketledger.dto.ShowSummary.TheaterSummary;
import com.ticketledger.service.cinema.PublicCinemaService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class TheaterController implements TheaterApi {

    private final PublicCinemaService cinemaService;

    @Override
    public ResponseEntity<ListResponse<CityResponse>> listCities(@Nullable String cursor) {
        return ResponseEntity.ok(cinemaService.cities(cursor));
    }

    @Override
    public ResponseEntity<ListResponse<TheaterSummary>> listPublicTheaters(
            @Nullable String city, @Nullable UUID cursor) {
        return ResponseEntity.ok(cinemaService.theaters(city, cursor));
    }

    @Override
    public ResponseEntity<TheaterSummary> getPublicTheater(UUID theaterId) {
        return ResponseEntity.ok(cinemaService.theater(theaterId));
    }
}
