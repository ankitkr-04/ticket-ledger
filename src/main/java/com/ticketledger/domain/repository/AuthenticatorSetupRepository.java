package com.ticketledger.domain.repository;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.AuthenticatorSetup;

/** The ID is the ID of the user. */
public interface AuthenticatorSetupRepository extends JpaRepository<AuthenticatorSetup, UUID> {

    @Modifying
    @Query("DELETE FROM AuthenticatorSetup s WHERE s.expiresAt < :now")
    int deleteExpired(@Param("now") Instant now);
}
