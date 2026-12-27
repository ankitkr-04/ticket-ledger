package com.ticketledger.domain.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.RefreshToken;
import com.ticketledger.domain.entity.User;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {
    /** Locked, so that two requests with the same token cannot both get a new one. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<RefreshToken> findByTokenHash(String tokenHash);

    @Query("""
            SELECT rt FROM RefreshToken rt
            WHERE rt.user.id = :userId AND rt.revoked = false AND rt.expiresAt > CURRENT_TIMESTAMP
            """)
    List<RefreshToken> findAllValidTokensByUser(@Param("userId") UUID userId);

    @Modifying
    void deleteByUser(User user);
}
