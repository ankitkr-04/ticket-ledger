package com.ticketledger.api.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.MeApi;
import com.ticketledger.dto.MeResponse;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.AccountService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class MeController implements MeApi {

    private final AccountService accountService;

    @Override
    public ResponseEntity<MeResponse> getMe(@AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(accountService.find(currentUser.getId()));
    }
}
