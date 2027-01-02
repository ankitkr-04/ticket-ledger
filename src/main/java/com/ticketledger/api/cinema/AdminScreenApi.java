package com.ticketledger.api.cinema;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.web.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.cinema.ChangeScreenRequest;
import com.ticketledger.dto.cinema.ChangeSeatPlanRequest;
import com.ticketledger.dto.cinema.ScreenResponse;
import com.ticketledger.dto.cinema.SeatPlanResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.show.CreateShowtimesRequest;
import com.ticketledger.dto.show.ShowtimeResponse;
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

    @Operation(
            summary = "Read the seat plan of a screen",
            description = "Seat types once at the top, then the seats by row. A show answers in the same shape.")
    @ApiError(value = ErrorCode.SCREEN_NOT_FOUND, when = NO_ACCESS)
    @GetMapping("/{screenId}/seat-plan")
    ResponseEntity<SeatPlanResponse> getSeatPlan(@PathVariable UUID screenId);

    @Operation(
            summary = "Save the seat plan of a screen",
            description =
                    "The whole plan at once, at most 1000 seats. Counts for new shows; those that exist keep their "
                            + "seats. The version is the one of the screen. If something is wrong, context names the seats: "
                            + "nameTwice, placeTwice, unknownType, and rowTwice names the rows.")
    @ApiError(value = ErrorCode.SCREEN_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.VERSION_OUTDATED, when = AdminTheaterApi.OUTDATED)
    @ApiError(
            value = ErrorCode.INVALID_SEAT_PLAN,
            when = "a row, a name or a place is there twice, a seat type is unknown, or there are too many seats")
    @PutMapping("/{screenId}/seat-plan")
    ResponseEntity<SeatPlanResponse> replaceSeatPlan(
            @PathVariable UUID screenId, @Valid @RequestBody ChangeSeatPlanRequest request);

    @Operation(
            summary = "Create shows",
            description =
                    "One for each start time, or none if one is not possible. Each is a DRAFT with copies of the seat "
                            + "plan and of the prices that fit best. Look at them with GET /admin/showtimes/{showtimeId}, then "
                            + "put it on sale with the status ACTIVE. The end is the start and the duration of the movie; the "
                            + "break of the theatre comes on top before the next show.")
    @ApiError(value = ErrorCode.SCREEN_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.MOVIE_NOT_FOUND, when = "the movie is unknown")
    @ApiError(value = ErrorCode.INVALID_REQUEST, when = "holdMinutes is not possible; errors names the limits")
    @ApiError(value = ErrorCode.INVALID_START_TIME, when = "a start is in the past or more than a year ahead")
    @ApiError(value = ErrorCode.SCREEN_WITHOUT_SEATS, when = "the screen has no seat plan")
    @ApiError(
            value = ErrorCode.SHOWTIMES_OVERLAP,
            when = "the screen is not free, or two of the new shows overlap; context names the start time")
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping("/{screenId}/showtimes")
    ResponseEntity<ListResponse<ShowtimeResponse>> createShowtimes(
            @PathVariable UUID screenId, @Valid @RequestBody CreateShowtimesRequest request);

    @Operation(summary = "Delete a screen", description = "Old shows and bookings stay.")
    @ApiError(value = ErrorCode.SCREEN_NOT_FOUND, when = NO_ACCESS)
    @ApiError(value = ErrorCode.HAS_COMING_SHOWS, when = "a show there is not over yet; drafts count too")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/{screenId}")
    ResponseEntity<Void> deleteScreen(@PathVariable UUID screenId);
}
