package com.ticketledger.domain.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.ScreenSeat;
import com.ticketledger.domain.entity.SeatType;

public interface ScreenSeatRepository extends JpaRepository<ScreenSeat, UUID> {

    long countByScreenId(UUID screenId);

    @Query("SELECT s FROM ScreenSeat s JOIN FETCH s.seatType WHERE s.screen.id = :screenId")
    List<ScreenSeat> findOfScreen(@Param("screenId") UUID screenId);

    @Modifying
    @Query("DELETE FROM ScreenSeat s WHERE s.screen.id = :screenId")
    void deleteOfScreen(@Param("screenId") UUID screenId);

    @Query("""
            SELECT new com.ticketledger.domain.repository.ScreenSeatRepository$SeatCount(s.screen.id, COUNT(s))
            FROM ScreenSeat s WHERE s.screen.id IN :screenIds GROUP BY s.screen.id
            """)
    List<SeatCount> countByScreen(@Param("screenIds") Collection<UUID> screenIds);

    record SeatCount(UUID screenId, long seats) {}

    @Query("SELECT DISTINCT s.seatType FROM ScreenSeat s WHERE s.screen.id = :screenId")
    List<SeatType> findTypes(@Param("screenId") UUID screenId);
}
