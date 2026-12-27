package com.ticketledger.dto;

import java.util.UUID;

public record SeatDetails(UUID seatId, String row, String number, String tier, Money price) {}
