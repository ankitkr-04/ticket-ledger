package com.ticketledger.dto.cinema;

import io.swagger.v3.oas.annotations.media.Schema;

public record CityResponse(@Schema(example = "Pune") String name) {}
