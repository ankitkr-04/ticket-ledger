package com.ticketledger.api.controller;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.AdminScreenApi;
import com.ticketledger.domain.enums.TheaterAction;
import com.ticketledger.dto.ChangeScreenRequest;
import com.ticketledger.dto.ChangeSeatPlanRequest;
import com.ticketledger.dto.CreateShowtimesRequest;
import com.ticketledger.dto.ListResponse;
import com.ticketledger.dto.ScreenResponse;
import com.ticketledger.dto.SeatPlanResponse;
import com.ticketledger.dto.ShowtimeResponse;
import com.ticketledger.service.AdminAuthorizationService;
import com.ticketledger.service.cinema.ScreenService;
import com.ticketledger.service.cinema.SeatPlanService;
import com.ticketledger.service.cinema.ShowtimePlanningService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class AdminScreenController implements AdminScreenApi {

    private final AdminAuthorizationService authorization;
    private final ScreenService screenService;
    private final SeatPlanService seatPlanService;
    private final ShowtimePlanningService planningService;

    @Override
    public ResponseEntity<ScreenResponse> changeScreen(UUID screenId, ChangeScreenRequest request) {
        UUID adminId = authorization.requireForScreen(TheaterAction.EDIT_SCREENS, screenId);
        return ResponseEntity.ok(screenService.change(screenId, request, adminId));
    }

    @Override
    public ResponseEntity<SeatPlanResponse> getSeatPlan(UUID screenId) {
        authorization.requireForScreen(TheaterAction.READ_THEATER, screenId);
        return ResponseEntity.ok(seatPlanService.find(screenId));
    }

    @Override
    public ResponseEntity<SeatPlanResponse> replaceSeatPlan(UUID screenId, ChangeSeatPlanRequest request) {
        UUID adminId = authorization.requireForScreen(TheaterAction.EDIT_SCREENS, screenId);
        return ResponseEntity.ok(seatPlanService.replace(screenId, request, adminId));
    }

    @Override
    public ResponseEntity<ListResponse<ShowtimeResponse>> createShowtimes(
            UUID screenId, CreateShowtimesRequest request) {
        UUID adminId = authorization.requireForScreen(TheaterAction.EDIT_SHOWS, screenId);
        return ResponseEntity.status(HttpStatus.CREATED).body(planningService.create(screenId, request, adminId));
    }

    @Override
    public ResponseEntity<Void> deleteScreen(UUID screenId) {
        UUID adminId = authorization.requireForScreen(TheaterAction.EDIT_SCREENS, screenId);
        screenService.hide(screenId, adminId);
        return ResponseEntity.noContent().build();
    }
}
