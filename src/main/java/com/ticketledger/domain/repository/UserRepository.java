package com.ticketledger.domain.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.User;

public interface UserRepository extends JpaRepository<User, UUID> {

    /** With lower(), because the index is on it. */
    @Query("SELECT u FROM User u WHERE lower(u.email) = lower(:email)")
    Optional<User> findByEmail(@Param("email") String email);

    @Query("SELECT COUNT(u) > 0 FROM User u WHERE lower(u.email) = lower(:email)")
    boolean existsByEmail(@Param("email") String email);

    /**
     * Finds deleted users too. This kind of lock lets others save rows that point to the user, such as a booking.
     */
    @Query(value = "SELECT id FROM users WHERE id = :id FOR NO KEY UPDATE", nativeQuery = true)
    Optional<UUID> lockAlsoIfDeleted(@Param("id") UUID id);

    /** For messages about money. All other queries do not find an account that is marked as deleted. */
    @Query(value = "SELECT email FROM users WHERE id = :id", nativeQuery = true)
    String findEmailAlsoIfDeleted(@Param("id") UUID id);
}
