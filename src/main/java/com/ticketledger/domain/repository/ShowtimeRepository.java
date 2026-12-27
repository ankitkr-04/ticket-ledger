package com.ticketledger.domain.repository;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.Showtime;

public interface ShowtimeRepository extends JpaRepository<Showtime, UUID> {

    @Query("SELECT s.screen.theater.id FROM Showtime s WHERE s.id = :showtimeId")
    Optional<UUID> findTheaterIdById(@Param("showtimeId") UUID showtimeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Showtime s WHERE s.id = :id")
    Optional<Showtime> findByIdWithLock(@Param("id") UUID id);

    /** Many bookings can hold this lock together, but nobody can pause the showtime until they are done. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT s FROM Showtime s WHERE s.id = :id")
    Optional<Showtime> findByIdWithSharedLock(@Param("id") UUID id);
}
