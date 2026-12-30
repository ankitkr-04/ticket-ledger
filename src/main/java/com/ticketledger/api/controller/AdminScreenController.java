package com.ticketledger.api.controller;

import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.AdminScreenApi;
import com.ticketledger.domain.enums.TheaterAction;
import com.ticketledger.dto.ChangeScreenRequest;
import com.ticketledger.dto.ScreenResponse;
import com.ticketledger.service.AdminAuthorizationService;
import com.ticketledger.service.cinema.ScreenService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class AdminScreenController implements AdminScreenApi {

    private final AdminAuthorizationService authorization;
    private final ScreenService screenService;

    @Override
    public ResponseEntity<ScreenResponse> changeScreen(UUID screenId, ChangeScreenRequest request) {
        UUID adminId = authorization.requireForScreen(TheaterAction.EDIT_SCREENS, screenId);
        return ResponseEntity.ok(screenService.change(screenId, request, adminId));
    }

    @Override
    public ResponseEntity<Void> deleteScreen(UUID screenId) {
        UUID adminId = authorization.requireForScreen(TheaterAction.EDIT_SCREENS, screenId);
        screenService.hide(screenId, adminId);
        return ResponseEntity.noContent().build();
    }
}
