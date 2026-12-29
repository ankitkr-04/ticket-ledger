package com.ticketledger.domain.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.RefreshToken;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    /** Only the ID, so that the session can be locked before anybody looks at the token. */
    @Query("SELECT rt.session.id FROM RefreshToken rt WHERE rt.tokenHash = :tokenHash")
    Optional<UUID> findSessionIdByTokenHash(@Param("tokenHash") String tokenHash);

    /** Call it with the session locked, because another request may be using the same token. */
    Optional<RefreshToken> findByTokenHash(String tokenHash);
}
