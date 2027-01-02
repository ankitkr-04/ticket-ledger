package com.ticketledger.api.report;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.api.rights.OwnerRightsApi;
import com.ticketledger.config.web.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.payment.DisputeListItem;
import com.ticketledger.dto.refund.RefundListItem;
import com.ticketledger.dto.rights.AuditLogEntry;
import com.ticketledger.exception.ErrorCode;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

/** What the owner can look up about all theatres. */
@Tag(name = "Owner")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.OWNER_PATH)
public interface OwnerReportApi {

    @Operation(
            summary = "List the refunds of all theatres",
            description = "Newest first, at most 100 at a time, with their names at the payment provider. Look there "
                    + "before you pay somebody by hand.")
    @ApiError(value = ErrorCode.API_ERROR, when = "needsPerson or the cursor cannot be read")
    @GetMapping("/refunds")
    ResponseEntity<ListResponse<RefundListItem>> listRefunds(
            @Parameter(
                            description = "true: only those that you have to settle (NEEDS_PERSON). false: only the "
                                    + "others. Missing: all.")
                    @RequestParam(required = false)
                    @Nullable Boolean needsPerson,
            @Parameter(description = OwnerRightsApi.CURSOR) @RequestParam(required = false) @Nullable UUID cursor);

    @Operation(
            summary = "List the disputes of all theatres",
            description =
                    "Customers who asked their bank for the money back. Newest first, at most 100 at a time, with "
                            + "their names at the payment provider. Answer them there. Our program only watches: the ticket "
                            + "stays valid.")
    @ApiError(value = ErrorCode.API_ERROR, when = "open or the cursor cannot be read")
    @GetMapping("/disputes")
    ResponseEntity<ListResponse<DisputeListItem>> listDisputes(
            @Parameter(description = "true: only those that have not ended. false: only the others. Missing: all.")
                    @RequestParam(required = false)
                    @Nullable Boolean open,
            @Parameter(description = OwnerRightsApi.CURSOR) @RequestParam(required = false) @Nullable UUID cursor);

    @Operation(
            summary = "Read the log of the platform",
            description = "What admins, the owner and the system did, in all theatres and to movies. Newest first, at "
                    + "most 100 at a time.")
    @ApiError(value = ErrorCode.API_ERROR, when = "the action or the cursor cannot be read")
    @GetMapping("/audit-log")
    ResponseEntity<ListResponse<AuditLogEntry>> readLog(
            @Parameter(description = "Only this action. Missing: all.") @RequestParam(required = false) @Nullable AdminLogAction action,
            @Parameter(description = OwnerRightsApi.CURSOR) @RequestParam(required = false) @Nullable UUID cursor);
}
