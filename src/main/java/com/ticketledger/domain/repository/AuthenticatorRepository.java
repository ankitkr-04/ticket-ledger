package com.ticketledger.domain.repository;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.Authenticator;

/** The ID is the ID of the user. */
public interface AuthenticatorRepository extends JpaRepository<Authenticator, UUID> {

    boolean existsByIdAndAskAtLoginIsTrue(UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Authenticator a WHERE a.id = :userId")
    Optional<Authenticator> findByIdWithLock(@Param("userId") UUID userId);
}
