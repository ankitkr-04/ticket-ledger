package com.ticketledger.domain.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.RefreshToken;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    /** Only the IDs, so that user and session can be locked before anybody looks at the token. */
    @Query(value = """
            SELECT s.user_id AS "userId", s.id AS "sessionId"
            FROM refresh_tokens rt JOIN sessions s ON s.id = rt.session_id
            WHERE rt.token_hash = :tokenHash
            """, nativeQuery = true)
    Optional<Owner> findOwner(@Param("tokenHash") String tokenHash);

    interface Owner {
        UUID getUserId();

        UUID getSessionId();
    }

    /** Call it with the session locked, because another request may be using the same token. */
    Optional<RefreshToken> findByTokenHash(String tokenHash);
}
