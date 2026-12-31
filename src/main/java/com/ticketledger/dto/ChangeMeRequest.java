package com.ticketledger.dto;

import java.util.Optional;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.util.Texts;

import io.swagger.v3.oas.annotations.media.Schema;

/** A missing field stays as it is. */
@SuppressWarnings("NullableOptional") // Jackson gives null for a missing field and an empty Optional for null.
public record ChangeMeRequest(
        @Schema(description = "null or an empty text removes it") @Nullable Optional<@Size(max = 255, message = "Full name must have at most 255 characters") @NoControlCharacters String>
                fullName,

        @Schema(description = "null removes it") @Nullable Optional<
                        @Size(max = 2000, message = "Address of the picture must have at most 2000 characters") @Pattern(regexp = "https://\\S+", message = "Address of the picture must begin with https://") @NoControlCharacters String>
                profileImageUrl) {

    public ChangeMeRequest {
        fullName = Texts.trim(fullName);
        profileImageUrl = Texts.trim(profileImageUrl);
    }
}
