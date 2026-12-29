package com.ticketledger.domain.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.SecurityEvent;

/** Can only add and read, on purpose. */
public interface SecurityEventRepository extends Repository<SecurityEvent, UUID> {

    SecurityEvent save(SecurityEvent event);

    @Query("SELECT e FROM SecurityEvent e WHERE e.id < :before ORDER BY e.id DESC")
    List<SecurityEvent> findPage(@Param("before") UUID before, Limit limit);
}
