package com.ticketledger.api;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.SettleRefundRequest;
import com.ticketledger.dto.SettledRefundResponse;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Owner")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.OWNER_REFUND_PATH)
public interface OwnerRefundApi {

    @Operation(
            summary = "Settle a refund by hand",
            description = "For a refund that needs a person, after you have paid the customer yourself. Look at the "
                    + "payment provider before you pay. We ask it once more too: if it has paid after all, that is saved "
                    + "instead, and the answer says ALREADY_PAID. If it has paid a part, the first answer names that part and "
                    + "the rest; pay only the rest, then send the request again with \"understood\": true. "
                    + "The same if the customer disputes the payment at the bank: do not pay while that is open. If it is "
                    + "lost, the customer has the money already, so choose DISPUTE. Otherwise the booking is REFUNDED, its "
                    + "seats are free, and the customer gets a mail that the money was paid back, or with DISPUTE that "
                    + "the bank has given it back.")
    @ApiError(value = ErrorCode.REFUND_NOT_FOUND, when = "the refund is unknown")
    @ApiError(
            value = ErrorCode.REFUND_NOT_OPEN_FOR_SETTLING,
            when = "it is still running, or finished or settled already; context.status names how it stands")
    @ApiError(
            value = ErrorCode.WARNING_NOT_CONFIRMED,
            when =
                    "\"understood\": true is missing, and the provider has paid a part or there is a dispute; context has "
                            + "warning, and for a part also alreadyPaid and rest")
    @ApiError(value = ErrorCode.NO_LOST_DISPUTE, when = "how is DISPUTE, but no dispute of this payment is lost")
    @ApiError(
            value = ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE,
            when = "the provider still works on it or gives no clear answer; nothing has changed, try again later")
    @ApiError(value = ErrorCode.CONCURRENCY_FAILURE, when = "the refund stayed locked too long; try again")
    @PostMapping("/{refundId}/settle")
    ResponseEntity<SettledRefundResponse> settleRefund(
            @PathVariable UUID refundId,
            @Valid @RequestBody SettleRefundRequest request,
            @Parameter(hidden = true) AuthenticatedUser currentUser);
}
