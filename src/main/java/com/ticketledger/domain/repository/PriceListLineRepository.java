package com.ticketledger.domain.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.PriceListLine;

public interface PriceListLineRepository extends JpaRepository<PriceListLine, UUID> {

    /** Lines about a hidden movie or screen are there too. They fit no new show. */
    @Query("""
            SELECT l FROM PriceListLine l JOIN FETCH l.seatType LEFT JOIN FETCH l.movie LEFT JOIN FETCH l.screen
            WHERE l.theater.id = :theaterId
            """)
    List<PriceListLine> findOfTheater(@Param("theaterId") UUID theaterId);

    @Modifying
    @Query("DELETE FROM PriceListLine l WHERE l.theater.id = :theaterId")
    void deleteOfTheater(@Param("theaterId") UUID theaterId);
}
