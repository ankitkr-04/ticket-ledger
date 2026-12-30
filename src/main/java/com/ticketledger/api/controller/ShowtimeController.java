package com.ticketledger.api.controller;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.ShowtimeApi;
import com.ticketledger.dto.ListResponse;
import com.ticketledger.dto.PublicShowtimeResponse;
import com.ticketledger.dto.SeatMapResponse;
import com.ticketledger.dto.ShowOnSaleResponse;
import com.ticketledger.dto.TakenSeatsResponse;
import com.ticketledger.service.cinema.PublicShowtimeService;
import com.ticketledger.util.CryptoUtil;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequiredArgsConstructor
public class ShowtimeController implements ShowtimeApi {

    private final PublicShowtimeService showtimeService;
    private final JsonMapper jsonMapper;

    @Override
    public ResponseEntity<ListResponse<ShowOnSaleResponse>> findShows(
            @Nullable UUID movieId,
            @Nullable UUID theaterId,
            @Nullable String city,
            @Nullable Instant from,
            @Nullable Instant to,
            @Nullable String cursor) {
        return ResponseEntity.ok(showtimeService.list(movieId, theaterId, city, from, to, cursor));
    }

    @Override
    public ResponseEntity<PublicShowtimeResponse> getShow(UUID showtimeId) {
        return ResponseEntity.ok(showtimeService.find(showtimeId));
    }

    @Override
    public ResponseEntity<SeatMapResponse> getSeatMap(UUID showtimeId) {
        return withETag(showtimeService.seatMap(showtimeId));
    }

    @Override
    public ResponseEntity<TakenSeatsResponse> getTakenSeats(UUID showtimeId) {
        return withETag(showtimeService.takenSeats(showtimeId));
    }

    /**
     * Spring answers 304 by itself if the client has this version already. The ETag is weak, because Tomcat does not
     * compress an answer with a strong one, and comes from the content, because updated_at is set before the commit and
     * can be older than what somebody has read. Without our own Cache-Control, Spring Security forbids browsers to
     * keep the answer.
     */
    private <T> ResponseEntity<T> withETag(T body) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noCache())
                .eTag("W/\"" + CryptoUtil.sha256(jsonMapper.writeValueAsString(body)) + "\"")
                .body(body);
    }
}
