package com.ticketledger.domain.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.OneTimeCode;
import com.ticketledger.domain.enums.CodePurpose;

public interface OneTimeCodeRepository extends JpaRepository<OneTimeCode, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM OneTimeCode c WHERE c.id = :id")
    Optional<OneTimeCode> findByIdWithLock(@Param("id") UUID id);

    /** Newest first. Only the IDs, because a row that is read before its lock can be out of date. */
    @Query("SELECT c.id FROM OneTimeCode c WHERE c.userId = :userId AND c.purpose = :purpose ORDER BY c.id DESC")
    List<UUID> findIds(@Param("userId") UUID userId, @Param("purpose") CodePurpose purpose, Limit limit);

    /**
     * The code and the other unused ones of the same user and purpose. All at once and sorted, because a right code
     * ends the others: two that first took their own one would wait for each other.
     */
    @Query(nativeQuery = true, value = """
            SELECT * FROM one_time_codes
            WHERE purpose = :purpose AND (id = :id OR used_at IS NULL
                AND user_id = (SELECT user_id FROM one_time_codes WHERE id = :id AND purpose = :purpose))
            ORDER BY id
            FOR NO KEY UPDATE
            """)
    List<OneTimeCode> lockWithOthersOfTheUser(@Param("id") UUID id, @Param("purpose") String purpose);

    /** Of every purpose that names the user. Sorted, like everywhere. */
    @Query(nativeQuery = true, value = """
            SELECT * FROM one_time_codes WHERE user_id = :userId AND used_at IS NULL ORDER BY id FOR NO KEY UPDATE
            """)
    List<OneTimeCode> lockUnusedOfUser(@Param("userId") UUID userId);

    /** For a purpose that names no user. Sorted, so that two who need several do not wait for each other. */
    @Query(nativeQuery = true, value = """
            SELECT * FROM one_time_codes
            WHERE purpose = :purpose AND lower(email) = lower(:email) AND used_at IS NULL
            ORDER BY id
            FOR NO KEY UPDATE
            """)
    List<OneTimeCode> lockUnusedOfEmail(@Param("email") String email, @Param("purpose") String purpose);

    /** Waiting registrations go with them. Leaves out what somebody uses at this moment. */
    @Modifying
    @Query(nativeQuery = true, value = """
            DELETE FROM one_time_codes WHERE id IN (
                SELECT id FROM one_time_codes WHERE created_at < :before FOR UPDATE SKIP LOCKED)
            """)
    int deleteOlderThan(@Param("before") Instant before);
}
