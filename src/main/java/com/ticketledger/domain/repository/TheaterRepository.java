package com.ticketledger.domain.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.ticketledger.domain.entity.Theater;

public interface TheaterRepository extends JpaRepository<Theater, UUID> {

    List<Theater> findByCity(String city);

    List<Theater> findByNameContainingIgnoreCase(String name);
}
