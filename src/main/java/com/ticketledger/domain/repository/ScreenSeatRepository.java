package com.ticketledger.domain.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.ScreenSeat;

public interface ScreenSeatRepository extends JpaRepository<ScreenSeat, UUID> {

    long countByScreenId(UUID screenId);

    @Query("""
            SELECT new com.ticketledger.domain.repository.ScreenSeatRepository$SeatCount(s.screen.id, COUNT(s))
            FROM ScreenSeat s WHERE s.screen.id IN :screenIds GROUP BY s.screen.id
            """)
    List<SeatCount> countByScreen(@Param("screenIds") Collection<UUID> screenIds);

    record SeatCount(UUID screenId, long seats) {}
}
