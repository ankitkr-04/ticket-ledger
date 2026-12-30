package com.ticketledger.domain.base;

import java.util.Comparator;

import com.ticketledger.domain.entity.SeatType;

/** A seat in the picture of a room, of a seat plan or of a show. */
public interface PlacedSeat {

    /** As people read them: Z before AA, and F2 before F12. */
    Comparator<PlacedSeat> BY_NAME = Comparator.comparingInt(
                    (PlacedSeat seat) -> seat.getSeatRow().length())
            .thenComparing(PlacedSeat::getSeatRow)
            .thenComparingInt(PlacedSeat::getSeatNumber);

    SeatType getSeatType();

    String getSeatRow();

    int getSeatNumber();

    int getX();

    int getY();

    boolean isWheelchair();
}
