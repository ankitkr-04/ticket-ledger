package com.ticketledger.dto.rights;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/** @param theaters where the admin may act; empty if nowhere */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AdminResponse(UUID id, String email, @Nullable String fullName, List<TheaterName> theaters) {

    public record TheaterName(UUID id, String name) {}
}
