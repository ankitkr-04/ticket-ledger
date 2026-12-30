package com.ticketledger.api;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.ChangeScreenRequest;
import com.ticketledger.dto.ScreenResponse;
import com.ticketledger.exception.ErrorCode;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Admin")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.ADMIN_SCREEN_PATH)
public interface AdminScreenApi {

    String NO_ACCESS = "the screen is unknown, or in a theatre where you have no access";

    @Operation(summary = "Rename a screen", description = "A missing name stays as it is.")
    @ApiError(value = ErrorCode.SCREEN_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.VERSION_OUTDATED, when = AdminTheaterApi.OUTDATED)
    @ApiError(value = ErrorCode.NAME_TAKEN, when = "the theatre already has a screen with this name")
    @PatchMapping("/{screenId}")
    ResponseEntity<ScreenResponse> changeScreen(
            @PathVariable UUID screenId, @Valid @RequestBody ChangeScreenRequest request);

    @Operation(summary = "Delete a screen", description = "Old shows and bookings stay.")
    @ApiError(value = ErrorCode.SCREEN_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.HAS_COMING_SHOWS, when = "a show there is not over yet; drafts count too")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/{screenId}")
    ResponseEntity<Void> deleteScreen(@PathVariable UUID screenId);
}
