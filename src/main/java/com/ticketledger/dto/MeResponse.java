package com.ticketledger.dto;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.domain.enums.UserRole;
import com.ticketledger.dto.AdminResponse.TheaterName;

/** @param theaters where you may act as an admin; empty for customers */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MeResponse(UUID id, String email, @Nullable String fullName, UserRole role, List<TheaterName> theaters) {}
