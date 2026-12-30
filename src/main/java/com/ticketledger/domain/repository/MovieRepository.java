package com.ticketledger.domain.repository;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.Movie;

public interface MovieRepository extends JpaRepository<Movie, UUID> {

    @Query("SELECT m.id FROM Movie m WHERE m.id IN :ids AND m.deletedAt IS NULL")
    Set<UUID> findVisibleIds(@Param("ids") Collection<UUID> ids);
}
