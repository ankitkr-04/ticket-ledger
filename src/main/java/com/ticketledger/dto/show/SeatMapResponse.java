package com.ticketledger.dto.show;

import java.util.List;

import com.ticketledger.dto.cinema.SeatRow;
import com.ticketledger.dto.show.ShowtimeDetailsResponse.PricedSeatType;

/** The seats of a show in the shape of a seat plan, without saying which are taken. */
public record SeatMapResponse(List<PricedSeatType> seatTypes, List<SeatRow> rows) {}
