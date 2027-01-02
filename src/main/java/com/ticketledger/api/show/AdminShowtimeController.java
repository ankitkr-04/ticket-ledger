package com.ticketledger.api.show;

import java.util.Objects;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.domain.enums.ShowtimeStatus;
import com.ticketledger.domain.enums.TheaterAction;
import com.ticketledger.dto.show.CancelShowtimeRequest;
import com.ticketledger.dto.show.CancelledShowtimeResponse;
import com.ticketledger.dto.show.ChangeBlockedSeatsRequest;
import com.ticketledger.dto.show.ChangeShowtimePricesRequest;
import com.ticketledger.dto.show.ChangeShowtimeRequest;
import com.ticketledger.dto.show.ShowtimeDetailsResponse;
import com.ticketledger.dto.show.ShowtimeResponse;
import com.ticketledger.dto.show.ShowtimeStatusResponse;
import com.ticketledger.dto.show.UpdateShowtimeStatusRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.cinema.ShowtimePlanningService;
import com.ticketledger.service.cinema.ShowtimeQueryService;
import com.ticketledger.service.cinema.ShowtimeStatusService;
import com.ticketledger.service.rights.AdminAuthorizationService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class AdminShowtimeController implements AdminShowtimeApi {

    private final ShowtimeStatusService showtimeStatusService;
    private final ShowtimePlanningService planningService;
    private final ShowtimeQueryService queryService;
    private final AdminAuthorizationService authorization;

    @Override
    public ResponseEntity<ShowtimeStatusResponse> updateShowtimeStatus(
            UUID showtimeId, UpdateShowtimeStatusRequest request, UUID idempotencyKey) {
        TheaterAction action =
                request.status() == ShowtimeStatus.PAUSED ? TheaterAction.PAUSE_SHOWTIME : TheaterAction.EDIT_SHOWS;
        UUID adminId = authorization.requireForShowtime(action, showtimeId);

        return ResponseEntity.ok(
                switch (request.status()) {
                    case ACTIVE -> showtimeStatusService.startSale(showtimeId, adminId, idempotencyKey);
                    case PAUSED ->
                        showtimeStatusService.pauseShowtime(
                                showtimeId, Objects.requireNonNull(request.reason()), adminId, idempotencyKey);
                    case DRAFT, CANCELLED -> throw new ApplicationException(ErrorCode.INVALID_STATUS_TRANSITION);
                });
    }

    @Override
    public ResponseEntity<CancelledShowtimeResponse> cancelShowtime(
            UUID showtimeId, CancelShowtimeRequest request, UUID idempotencyKey) {
        UUID adminId = authorization.requireForShowtime(TheaterAction.CANCEL_SHOWTIME, showtimeId);
        return ResponseEntity.ok(
                showtimeStatusService.cancel(showtimeId, request.reason(), request.note(), adminId, idempotencyKey));
    }

    @Override
    public ResponseEntity<ShowtimeDetailsResponse> getShowtime(UUID showtimeId) {
        authorization.requireForShowtime(TheaterAction.READ_THEATER, showtimeId);
        return ResponseEntity.ok(queryService.find(showtimeId));
    }

    @Override
    public ResponseEntity<ShowtimeResponse> changeShowtime(UUID showtimeId, ChangeShowtimeRequest request) {
        UUID adminId = authorization.requireForShowtime(TheaterAction.EDIT_SHOWS, showtimeId);
        return ResponseEntity.ok(planningService.change(showtimeId, request, adminId));
    }

    @Override
    public ResponseEntity<Void> deleteShowtime(UUID showtimeId) {
        UUID adminId = authorization.requireForShowtime(TheaterAction.EDIT_SHOWS, showtimeId);
        planningService.hide(showtimeId, adminId);
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<ShowtimeDetailsResponse> changePrices(UUID showtimeId, ChangeShowtimePricesRequest request) {
        UUID adminId = authorization.requireForShowtime(TheaterAction.EDIT_PRICES, showtimeId);
        return ResponseEntity.ok(planningService.changePrices(showtimeId, request, adminId));
    }

    @Override
    public ResponseEntity<ShowtimeDetailsResponse> changeBlockedSeats(
            UUID showtimeId, ChangeBlockedSeatsRequest request) {
        UUID adminId = authorization.requireForShowtime(TheaterAction.EDIT_SHOWS, showtimeId);
        return ResponseEntity.ok(planningService.changeBlockedSeats(showtimeId, request, adminId));
    }
}
