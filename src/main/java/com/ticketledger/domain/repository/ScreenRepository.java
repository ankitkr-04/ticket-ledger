package com.ticketledger.domain.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.Screen;

public interface ScreenRepository extends JpaRepository<Screen, UUID> {

    @Query("SELECT s.theater.id FROM Screen s WHERE s.id = :id")
    Optional<UUID> findTheaterIdById(@Param("id") UUID id);
}
