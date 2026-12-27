package com.ticketledger.domain.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.AdminTheaterAccess;
import com.ticketledger.domain.entity.Theater;
import com.ticketledger.domain.entity.User;

public interface AdminTheaterAccessRepository extends JpaRepository<AdminTheaterAccess, UUID> {

    @Query(
            "SELECT COUNT(ata) > 0 FROM AdminTheaterAccess ata WHERE ata.user.id = :userId AND ata.theater.id = :theaterId AND ata.revokedAt IS NULL")
    boolean existsByUserIdAndTheaterId(@Param("userId") UUID userId, @Param("theaterId") UUID theaterId);

    @Query("SELECT ata.theater FROM AdminTheaterAccess ata WHERE ata.user.id = :userId AND ata.revokedAt IS NULL")
    List<Theater> findTheatersByUserId(@Param("userId") UUID userId);

    @Query("SELECT ata.user FROM AdminTheaterAccess ata WHERE ata.theater.id = :theaterId AND ata.revokedAt IS NULL")
    List<User> findAdminsByTheaterId(@Param("theaterId") UUID theaterId);

    /**
     * Find access record by user and theater (active or revoked)
     */
    @Query("SELECT ata FROM AdminTheaterAccess ata WHERE ata.user.id = :userId AND ata.theater.id = :theaterId")
    AdminTheaterAccess findByUserIdAndTheaterId(@Param("userId") UUID userId, @Param("theaterId") UUID theaterId);

    /**
     * Delete access by user and theater
     */
    void deleteByUserIdAndTheaterId(UUID userId, UUID theaterId);

    long countByUserId(UUID userId);
}
