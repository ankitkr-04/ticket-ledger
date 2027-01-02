package com.ticketledger.dto.common;

import java.util.List;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/** @param nextCursor send it as {@code cursor} to get the next page. Left out on the last one. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ListResponse<T>(List<T> items, @Nullable String nextCursor) {}
