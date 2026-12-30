package com.ticketledger.domain.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.RecoveryCode;

public interface RecoveryCodeRepository extends JpaRepository<RecoveryCode, UUID> {

    Optional<RecoveryCode> findByUserIdAndCodeHashAndUsedAtIsNull(UUID userId, String codeHash);

    int countByUserIdAndUsedAtIsNull(UUID userId);

    @Modifying
    @Query("DELETE FROM RecoveryCode c WHERE c.userId = :userId")
    void deleteAllOfUser(@Param("userId") UUID userId);
}
