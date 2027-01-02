package com.ticketledger.api.refund;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.web.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.refund.SettleRefundRequest;
import com.ticketledger.dto.refund.SettledRefundResponse;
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
                    + "If the customer disputes the payment at the bank, the answer says what that means for the money: "
                    + "do not pay while a dispute is open. Then send \"understoodDispute\": true. If disputes have given the "
                    + "customer all that is still owed, choose DISPUTE; if only a part, pay the rest first. Afterwards the "
                    + "booking is REFUNDED, its seats are free, and the customer gets a mail that says who has paid. If the "
                    + "bank takes the money back later, the refund waits for you again.")
    @ApiError(value = ErrorCode.REFUND_NOT_FOUND, when = "the refund is unknown")
    @ApiError(
            value = ErrorCode.REFUND_NOT_OPEN_FOR_SETTLING,
            when = "it is still running, or finished or settled already; context.status names how it stands")
    @ApiError(
            value = ErrorCode.WARNING_NOT_CONFIRMED,
            when =
                    "the provider has paid a part and \"understood\": true is missing, or there is a dispute and "
                            + "\"understoodDispute\": true is missing; context has warning, and for a part also alreadyPaid and rest")
    @ApiError(
            value = ErrorCode.DISPUTE_COVERS_TOO_LITTLE,
            when = "how is DISPUTE, but the customer has not got all of the money through lost or prevented disputes; "
                    + "context.stillOwed names the difference")
    @ApiError(
            value = ErrorCode.REFERENCE_COVERS_TOO_LITTLE,
            when =
                    "how is PROVIDER_DASHBOARD, but the refund with this ID has failed, or it is a part that was counted "
                            + "before; context.stillOwed names what is missing")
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
