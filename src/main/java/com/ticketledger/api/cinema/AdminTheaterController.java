package com.ticketledger.api.cinema;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.domain.enums.TheaterAction;
import com.ticketledger.dto.booking.CheckInRequest;
import com.ticketledger.dto.booking.CheckInResponse;
import com.ticketledger.dto.cinema.ChangePriceListRequest;
import com.ticketledger.dto.cinema.ChangeSeatTypeRequest;
import com.ticketledger.dto.cinema.ChangeTheaterRulesRequest;
import com.ticketledger.dto.cinema.CreateScreenRequest;
import com.ticketledger.dto.cinema.CreateSeatTypeRequest;
import com.ticketledger.dto.cinema.PriceListResponse;
import com.ticketledger.dto.cinema.ScreenResponse;
import com.ticketledger.dto.cinema.SeatTypeResponse;
import com.ticketledger.dto.cinema.TheaterResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.show.ShowtimeResponse;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.booking.CheckInService;
import com.ticketledger.service.cinema.PriceListService;
import com.ticketledger.service.cinema.ScreenService;
import com.ticketledger.service.cinema.SeatTypeService;
import com.ticketledger.service.cinema.ShowtimeQueryService;
import com.ticketledger.service.cinema.TheaterService;
import com.ticketledger.service.rights.AdminAuthorizationService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class AdminTheaterController implements AdminTheaterApi {

    private final AdminAuthorizationService authorization;
    private final TheaterService theaterService;
    private final ScreenService screenService;
    private final SeatTypeService seatTypeService;
    private final PriceListService priceListService;
    private final ShowtimeQueryService showtimeQueryService;
    private final CheckInService checkInService;

    @Override
    public ResponseEntity<ListResponse<TheaterResponse>> listTheaters(
            @Nullable UUID cursor, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(theaterService.listOf(currentUser.getId(), cursor));
    }

    @Override
    public ResponseEntity<TheaterResponse> getTheater(UUID theaterId) {
        authorization.requireForTheater(TheaterAction.READ_THEATER, theaterId);
        return ResponseEntity.ok(theaterService.find(theaterId));
    }

    @Override
    public ResponseEntity<TheaterResponse> changeTheaterRules(UUID theaterId, ChangeTheaterRulesRequest request) {
        UUID adminId = authorization.requireForTheater(TheaterAction.EDIT_THEATER, theaterId);
        return ResponseEntity.ok(theaterService.changeRules(theaterId, request, adminId));
    }

    @Override
    public ResponseEntity<CheckInResponse> checkIn(UUID theaterId, CheckInRequest request) {
        UUID adminId = authorization.requireForTheater(TheaterAction.CHECK_IN, theaterId);
        return ResponseEntity.ok(checkInService.checkIn(theaterId, request.code(), adminId));
    }

    @Override
    public ResponseEntity<ListResponse<ScreenResponse>> listScreens(UUID theaterId, @Nullable UUID cursor) {
        authorization.requireForTheater(TheaterAction.READ_THEATER, theaterId);
        return ResponseEntity.ok(screenService.list(theaterId, cursor));
    }

    @Override
    public ResponseEntity<ScreenResponse> createScreen(UUID theaterId, CreateScreenRequest request) {
        UUID adminId = authorization.requireForTheater(TheaterAction.EDIT_SCREENS, theaterId);
        return ResponseEntity.status(HttpStatus.CREATED).body(screenService.create(theaterId, request, adminId));
    }

    @Override
    public ResponseEntity<ListResponse<SeatTypeResponse>> listSeatTypes(UUID theaterId, @Nullable UUID cursor) {
        authorization.requireForTheater(TheaterAction.READ_THEATER, theaterId);
        return ResponseEntity.ok(seatTypeService.list(theaterId, cursor));
    }

    @Override
    public ResponseEntity<SeatTypeResponse> createSeatType(UUID theaterId, CreateSeatTypeRequest request) {
        UUID adminId = authorization.requireForTheater(TheaterAction.EDIT_SCREENS, theaterId);
        return ResponseEntity.status(HttpStatus.CREATED).body(seatTypeService.create(theaterId, request, adminId));
    }

    @Override
    public ResponseEntity<SeatTypeResponse> changeSeatType(
            UUID theaterId, UUID seatTypeId, ChangeSeatTypeRequest request) {
        UUID adminId = authorization.requireForTheater(TheaterAction.EDIT_SCREENS, theaterId);
        return ResponseEntity.ok(seatTypeService.change(theaterId, seatTypeId, request, adminId));
    }

    @Override
    public ResponseEntity<Void> deleteSeatType(UUID theaterId, UUID seatTypeId) {
        UUID adminId = authorization.requireForTheater(TheaterAction.EDIT_SCREENS, theaterId);
        seatTypeService.hide(theaterId, seatTypeId, adminId);
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<PriceListResponse> getPrices(UUID theaterId) {
        authorization.requireForTheater(TheaterAction.READ_THEATER, theaterId);
        return ResponseEntity.ok(priceListService.find(theaterId));
    }

    @Override
    public ResponseEntity<PriceListResponse> replacePrices(UUID theaterId, ChangePriceListRequest request) {
        UUID adminId = authorization.requireForTheater(TheaterAction.EDIT_PRICES, theaterId);
        return ResponseEntity.ok(priceListService.replace(theaterId, request, adminId));
    }

    @Override
    public ResponseEntity<ListResponse<ShowtimeResponse>> listShowtimes(
            UUID theaterId, @Nullable Instant from, @Nullable Instant to, @Nullable String cursor) {
        authorization.requireForTheater(TheaterAction.READ_THEATER, theaterId);
        return ResponseEntity.ok(showtimeQueryService.list(theaterId, from, to, cursor));
    }
}
