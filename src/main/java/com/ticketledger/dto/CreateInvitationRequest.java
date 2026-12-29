package com.ticketledger.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.hibernate.validator.constraints.UniqueElements;
import org.jspecify.annotations.Nullable;

/** @param note for the owner, for example who gets the code */
public record CreateInvitationRequest(
        @NotEmpty(message = "At least one theatre must be named") @Size(max = 20, message = "At most 20 theatres can be named") @UniqueElements(message = "Each theatre may be named only once")
        List<@NotNull UUID> theaterIds,

        @Size(max = 200, message = "Note must have at most 200 characters") @Nullable String note) {}
