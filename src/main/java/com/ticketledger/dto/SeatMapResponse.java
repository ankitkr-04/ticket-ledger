package com.ticketledger.dto;

import java.util.List;

import com.ticketledger.dto.ShowtimeDetailsResponse.PricedSeatType;

/** The seats of a show in the shape of a seat plan, without saying which are taken. */
public record SeatMapResponse(List<PricedSeatType> seatTypes, List<SeatRow> rows) {}
