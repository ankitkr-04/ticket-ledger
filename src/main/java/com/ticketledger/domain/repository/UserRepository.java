package com.ticketledger.domain.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.User;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    /** For messages about money. All other queries do not find an account that is marked as deleted. */
    @Query(value = "SELECT email FROM users WHERE id = :id", nativeQuery = true)
    String findEmailAlsoIfDeleted(@Param("id") UUID id);
}
