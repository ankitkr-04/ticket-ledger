package com.ticketledger.dto.booking;

import java.util.Locale;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;
import org.springframework.lang.Contract;

import com.ticketledger.annotation.NoControlCharacters;

import io.swagger.v3.oas.annotations.media.Schema;

public record CheckInRequest(
        @Schema(description = "From the QR code, or typed by hand in capital or small letters")
        @NotBlank(message = "Code is required") @Size(max = 100, message = "Code must have at most 100 characters") @NoControlCharacters
        String code) {

    public CheckInRequest {
        code = inCapitals(code);
    }

    @Contract("!null -> !null")
    private static @Nullable String inCapitals(@Nullable String code) {
        return code == null ? null : code.strip().toUpperCase(Locale.ROOT);
    }

    /** Spring logs requests in development. */
    @Override
    public String toString() {
        return "CheckInRequest";
    }
}
