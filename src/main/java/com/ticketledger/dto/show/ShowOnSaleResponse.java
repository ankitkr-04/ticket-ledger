package com.ticketledger.dto.show;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.ticketledger.dto.common.Money;

import io.swagger.v3.oas.annotations.media.Schema;

/** A show in a list for customers. Fields without a value are left out. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ShowOnSaleResponse(
        @JsonUnwrapped ShowSummary show,

        @Schema(description = "Of the cheapest seat type") @Nullable Money priceFrom,

        @Schema(description = "Of the most expensive seat type") @Nullable Money priceTo,

        long freeSeats) {}
