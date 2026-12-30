package com.ticketledger.domain.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.ShowtimePrice;

public interface ShowtimePriceRepository extends JpaRepository<ShowtimePrice, UUID> {

    @Query("SELECT p FROM ShowtimePrice p WHERE p.showtime.id = :showtimeId")
    List<ShowtimePrice> findOfShowtime(@Param("showtimeId") UUID showtimeId);

    /** For an answer, with the names. */
    @Query("SELECT p FROM ShowtimePrice p JOIN FETCH p.seatType WHERE p.showtime.id = :showtimeId")
    List<ShowtimePrice> findWithTypeOfShowtime(@Param("showtimeId") UUID showtimeId);
}
