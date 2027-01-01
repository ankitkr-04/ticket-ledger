package com.ticketledger.domain.repository;

import java.time.Instant;
import java.util.Collection;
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

import com.ticketledger.domain.entity.Refund;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.RefundStatus;

public interface RefundRepository extends JpaRepository<Refund, UUID> {

    /**
     * Reserves a refund that is due, until {@code leaseEnd}. The request, the listener and the jobs of all servers
     * come through here, so only one of them asks Stripe.
     *
     * @return 1 if the caller has it now, otherwise 0
     */
    @Modifying(clearAutomatically = true)
    @Query("""
            UPDATE Refund r
            SET r.attempts = r.attempts + 1,
                r.firstSentAt = COALESCE(r.firstSentAt, :now),
                r.nextAttemptAt = :leaseEnd,
                r.updatedAt = :now,
                r.version = r.version + 1
            WHERE r.id = :id AND r.status IN (RefundStatus.OPEN, RefundStatus.PENDING) AND r.nextAttemptAt <= :now
            """)
    int claim(@Param("id") UUID id, @Param("now") Instant now, @Param("leaseEnd") Instant leaseEnd);

    @Query("""
            SELECT r.id FROM Refund r
            WHERE r.status IN (RefundStatus.OPEN, RefundStatus.PENDING) AND r.nextAttemptAt <= :now
            ORDER BY r.nextAttemptAt
            """)
    List<UUID> findDue(@Param("now") Instant now, Limit limit);

    /** Like {@link #claim}, but for a second look at a refund that the provider has paid. */
    @Modifying(clearAutomatically = true)
    @Query("""
            UPDATE Refund r
            SET r.lookAgainAt = :leaseEnd, r.updatedAt = :now, r.version = r.version + 1
            WHERE r.id = :id AND r.status = RefundStatus.SUCCEEDED AND r.providerRefundId IS NOT NULL
              AND r.settledAt IS NULL AND r.lookAgainAt <= :now
            """)
    int claimLook(@Param("id") UUID id, @Param("now") Instant now, @Param("leaseEnd") Instant leaseEnd);

    @Query("SELECT r.id FROM Refund r WHERE r.lookAgainAt <= :now ORDER BY r.lookAgainAt")
    List<UUID> findToLookAgain(@Param("now") Instant now, Limit limit);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Refund r WHERE r.id = :id")
    Optional<Refund> findByIdWithLock(@Param("id") UUID id);

    /** What has to be locked before the refund itself. */
    @Query("SELECT r.payment.id AS paymentId, r.booking.id AS bookingId FROM Refund r WHERE r.id = :id")
    Optional<Owners> findOwners(@Param("id") UUID id);

    Optional<Refund> findByRequestKey(UUID requestKey);

    /**
     * What the customers of these bookings get instead of a ticket, at most one for each. Not a refused one, because
     * the ticket is valid again then, and not a second charge, which says nothing about the ticket.
     */
    @Query("""
            SELECT r FROM Refund r
            WHERE r.booking.id IN :bookingIds
              AND r.status <> RefundStatus.REFUSED AND r.kind <> RefundKind.DUPLICATE_PAYMENT
            """)
    List<Refund> findInsteadOfTickets(@Param("bookingIds") Collection<UUID> bookingIds);

    /** The newest first, in any state. */
    @Query("SELECT r FROM Refund r WHERE r.booking.id = :bookingId ORDER BY r.id DESC")
    List<Refund> findAllOfBooking(@Param("bookingId") UUID bookingId);

    /** Reads no entity, because the row can change until it is locked. */
    @Query("SELECT r.id FROM Refund r WHERE r.payment.id = :paymentId AND r.status <> RefundStatus.REFUSED")
    Optional<UUID> findIdNotRefusedOfPayment(@Param("paymentId") UUID paymentId);

    /** The database allows only one that was not refused. */
    @Query("SELECT r FROM Refund r WHERE r.payment.id = :paymentId AND r.status <> RefundStatus.REFUSED")
    Optional<Refund> findNotRefusedOfPayment(@Param("paymentId") UUID paymentId);

    /** Written out and not as a parameter, so that PostgreSQL can use the index that holds only these. */
    String UNFINISHED = " r.status IN (RefundStatus.OPEN, RefundStatus.PENDING, RefundStatus.NEEDS_PERSON) ";

    /**
     * Finds the IDs of the page first, which are all in one index. In one step PostgreSQL may go through the refunds of
     * all theatres instead.
     */
    String PAGE_OF_THEATER = """
            SELECT page FROM Refund page JOIN FETCH page.payment JOIN FETCH page.booking b
            JOIN FETCH b.showtime s JOIN FETCH s.screen c JOIN FETCH c.theater
            WHERE page.id IN (SELECT r.id FROM Refund r WHERE r.theater.id = :theaterId AND r.id < :before AND
            """;

    String NEWEST_FIRST = " ORDER BY r.id DESC LIMIT :count) ORDER BY page.id DESC";

    @Query(PAGE_OF_THEATER + UNFINISHED + NEWEST_FIRST)
    List<Refund> findUnfinishedOfTheater(
            @Param("theaterId") UUID theaterId, @Param("before") UUID before, @Param("count") int count);

    @Query(PAGE_OF_THEATER + " NOT (" + UNFINISHED + ")" + NEWEST_FIRST)
    List<Refund> findFinishedOfTheater(
            @Param("theaterId") UUID theaterId, @Param("before") UUID before, @Param("count") int count);

    /** Of all theatres, also hidden ones. */
    @Query("""
            SELECT r FROM Refund r JOIN FETCH r.payment JOIN FETCH r.booking b
            JOIN FETCH b.showtime s JOIN FETCH s.screen c JOIN FETCH c.theater
            WHERE r.status IN :statuses AND r.id < :before
            ORDER BY r.id DESC
            """)
    List<Refund> findPageWithStatus(
            @Param("statuses") Collection<RefundStatus> statuses, @Param("before") UUID before, Limit limit);

    @Query("""
            SELECT r.id FROM Refund r
            WHERE r.payment.provider = :provider AND r.providerRefundId = :providerRefundId
            """)
    List<UUID> findIdsByProviderRefundId(
            @Param("provider") PaymentProvider provider, @Param("providerRefundId") String providerRefundId);

    @Query("""
            SELECT r.id FROM Refund r
            WHERE r.payment.provider = :provider AND r.payment.providerTransactionId = :providerTransactionId
              AND r.status <> RefundStatus.REFUSED
            """)
    List<UUID> findIdsByProviderTransactionId(
            @Param("provider") PaymentProvider provider, @Param("providerTransactionId") String providerTransactionId);

    @Query("SELECT COUNT(r) > 0 FROM Refund r WHERE r.theater.id = :theaterId AND" + UNFINISHED)
    boolean existsUnfinishedInTheater(@Param("theaterId") UUID theaterId);

    long countByStatus(RefundStatus status);

    interface Owners {
        UUID getPaymentId();

        UUID getBookingId();
    }
}
