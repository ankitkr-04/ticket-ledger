package com.ticketledger.api.report;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.ticketledger.api.cinema.AdminTheaterApi;
import com.ticketledger.api.docs.ApiError;
import com.ticketledger.api.rights.OwnerRightsApi;
import com.ticketledger.api.show.AdminShowtimeApi;
import com.ticketledger.config.web.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.dto.booking.BookingListItem;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.refund.RefundListItem;
import com.ticketledger.dto.rights.AuditLogEntry;
import com.ticketledger.exception.ErrorCode;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

/** What the admins of a theatre can look up about its bookings, money and work. */
@Tag(name = "Admin")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.ADMIN_PATH)
public interface AdminReportApi {

    @Operation(
            summary = "List the bookings of a showtime",
            description = "Newest first, at most 100 at a time. Customers with their name only; one booking alone also "
                    + "tells the email.")
    @ApiError(value = ErrorCode.SHOWTIME_NOT_FOUND, when = AdminShowtimeApi.NO_ACCESS)
    @ApiError(value = ErrorCode.API_ERROR, when = "the status or the cursor cannot be read")
    @GetMapping("/showtimes/{showtimeId}/bookings")
    ResponseEntity<ListResponse<BookingListItem>> listBookings(
            @PathVariable UUID showtimeId,
            @Parameter(description = "Only bookings in this state. Missing: all.")
                    @RequestParam(required = false)
                    @Nullable BookingStatus status,
            @Parameter(description = OwnerRightsApi.CURSOR) @RequestParam(required = false) @Nullable UUID cursor);

    @Operation(
            summary = "List the refunds of a theatre",
            description = "Those that are not finished first, then newest first, at most 100 at a time. nextStep says "
                    + "what to do. A refund that finishes while you turn the pages can appear a second time.")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = AdminTheaterApi.NO_ACCESS)
    @ApiError(value = ErrorCode.API_ERROR, when = "open or the cursor cannot be read")
    @GetMapping("/theaters/{theaterId}/refunds")
    ResponseEntity<ListResponse<RefundListItem>> listRefunds(
            @PathVariable UUID theaterId,
            @Parameter(
                            description =
                                    "true: only those that are not finished (OPEN, PENDING, NEEDS_PERSON). false: "
                                            + "only finished ones. Missing: all.")
                    @RequestParam(required = false)
                    @Nullable Boolean open,
            @Parameter(description = OwnerRightsApi.CURSOR) @RequestParam(required = false) @Nullable String cursor);

    @Operation(
            summary = "Read the log of a theatre",
            description = "What admins and the system did there. Newest first, at most 100 at a time.")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = AdminTheaterApi.NO_ACCESS)
    @ApiError(value = ErrorCode.API_ERROR, when = "the action or the cursor cannot be read")
    @GetMapping("/theaters/{theaterId}/audit-log")
    ResponseEntity<ListResponse<AuditLogEntry>> readLog(
            @PathVariable UUID theaterId,
            @Parameter(description = "Only this action. Missing: all.") @RequestParam(required = false) @Nullable AdminLogAction action,
            @Parameter(description = OwnerRightsApi.CURSOR) @RequestParam(required = false) @Nullable UUID cursor);
}
