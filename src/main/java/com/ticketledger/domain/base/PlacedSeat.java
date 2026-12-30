package com.ticketledger.domain.base;

import com.ticketledger.domain.entity.SeatType;

/** A seat in the picture of a room, of a seat plan or of a show. */
public interface PlacedSeat {

    SeatType getSeatType();

    String getSeatRow();

    int getSeatNumber();

    int getX();

    int getY();

    boolean isWheelchair();
}
