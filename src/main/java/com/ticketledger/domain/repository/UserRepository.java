package com.ticketledger.domain.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.UserRole;

public interface UserRepository extends JpaRepository<User, UUID> {

    /** With lower(), because the index is on it. */
    @Query("SELECT u FROM User u WHERE lower(u.email) = lower(:email)")
    Optional<User> findByEmail(@Param("email") String email);

    /** Only the ID, for whoever locks the row next and must not have an old copy of it. */
    @Query("SELECT u.id FROM User u WHERE lower(u.email) = lower(:email)")
    Optional<UUID> findIdByEmail(@Param("email") String email);

    @Query("SELECT COUNT(u) > 0 FROM User u WHERE lower(u.email) = lower(:email)")
    boolean existsByEmail(@Param("email") String email);

    /**
     * Finds deleted users too. This kind of lock lets others save rows that point to the user, such as a booking.
     */
    @Query(value = "SELECT id FROM users WHERE id = :id FOR NO KEY UPDATE", nativeQuery = true)
    Optional<UUID> lockAlsoIfDeleted(@Param("id") UUID id);

    /**
     * For whoever gives this customer a hold or a ticket. It waits for somebody who deletes the account at this moment,
     * and the other way round. Call it last: nobody who holds the lock on a user waits for a booking or a seat.
     *
     * @return empty if the account is deleted
     */
    @Query(value = "SELECT id FROM users WHERE id = :id AND deleted_at IS NULL FOR SHARE", nativeQuery = true)
    Optional<UUID> lockUnlessDeleted(@Param("id") UUID id);

    boolean existsByRoleAndDisabledAtIsNull(UserRole role);

    /** Nobody else can add or change a user until the transaction ends. Reading goes on. */
    @Modifying
    @Query(value = "LOCK TABLE users IN SHARE ROW EXCLUSIVE MODE", nativeQuery = true)
    void lockCreationOfFirstOwner();

    @Query("""
            SELECT u FROM User u
            WHERE u.role = :role AND u.id <> :systemUserId AND u.id < :before
            ORDER BY u.id DESC
            """)
    List<User> findPageWithout(
            @Param("role") UserRole role,
            @Param("systemUserId") UUID systemUserId,
            @Param("before") UUID before,
            Limit limit);

    /** Not those who are deleted. */
    @Query("""
            SELECT new com.ticketledger.domain.repository.UserRepository$Person(u.id, u.fullName, u.email)
            FROM User u WHERE u.id IN :ids
            """)
    List<Person> findPeople(@Param("ids") Collection<UUID> ids);

    record Person(UUID id, @Nullable String fullName, String email) {}

    /** @return 0 if the password is another one by now */
    @Modifying
    @Query(value = """
            UPDATE users SET password_hash = :newHash, version = version + 1, updated_at = now()
            WHERE id = :id AND password_hash = :oldHash AND deleted_at IS NULL
            """, nativeQuery = true)
    int replacePasswordHash(@Param("id") UUID id, @Param("oldHash") String oldHash, @Param("newHash") String newHash);

    /** @return 0 if there is nothing to look up: too early, already known as leaked, or the password is another one */
    @Modifying
    @Query(value = """
            UPDATE users SET password_checked_at = :now
            WHERE id = :id AND password_hash = :hash AND password_leaked_at IS NULL AND deleted_at IS NULL
                AND (password_checked_at IS NULL OR password_checked_at < :lookedBefore)
            """, nativeQuery = true)
    int beginPasswordCheck(
            @Param("id") UUID id,
            @Param("hash") String hash,
            @Param("now") Instant now,
            @Param("lookedBefore") Instant lookedBefore);

    /** The next login looks again. Changes nothing if another check began since then. */
    @Modifying
    @Query(value = """
            UPDATE users SET password_checked_at = NULL WHERE id = :id AND password_checked_at = :began
            """, nativeQuery = true)
    void forgetPasswordCheck(@Param("id") UUID id, @Param("began") Instant began);

    /** For messages about money. All other queries do not find an account that is marked as deleted. */
    @Query(value = "SELECT email FROM users WHERE id = :id", nativeQuery = true)
    String findEmailAlsoIfDeleted(@Param("id") UUID id);
}
