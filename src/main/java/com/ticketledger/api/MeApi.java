package com.ticketledger.api;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import com.ticketledger.config.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.MeResponse;
import com.ticketledger.security.AuthenticatedUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Me")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.ME_PATH)
public interface MeApi {

    @Operation(
            summary = "Read your own account",
            description = "Who you are, your role, and for an admin the theatres where you may act now.")
    @GetMapping
    ResponseEntity<MeResponse> getMe(@Parameter(hidden = true) AuthenticatedUser currentUser);
}
