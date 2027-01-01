package com.ticketledger.domain.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.base.BaseEntity;
import com.ticketledger.domain.enums.BookingStatus;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "bookings")
@Getter
@Setter
@NoArgsConstructor
public class Booking extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "showtime_id", nullable = false)
    private Showtime showtime;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "booking_status")
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    private BookingStatus status = BookingStatus.HELD;

    @Column(name = "locked_until")
    private @Nullable Instant lockedUntil;

    @Column(name = "system_cancellation_reason")
    private @Nullable String systemCancellationReason;

    @Column(name = "confirmed_at")
    private @Nullable Instant confirmedAt;

    @Column(name = "cancelled_at")
    private @Nullable Instant cancelledAt;

    @Column(name = "completed_at")
    private @Nullable Instant completedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version = 0L;

    private void recordTimeOf(BookingStatus newStatus) {
        switch (newStatus) {
            case CONFIRMED -> confirmedAt = Instant.now();
            case COMPLETED -> completedAt = Instant.now();
            case CANCELLED, SYSTEM_CANCELLED -> cancelledAt = Instant.now();
            default -> {}
        }
    }

    public boolean hasValidTicket() {
        return status.isTicket() && !showtime.isCancelled();
    }

    /** @throws IllegalStateException if the state machine does not allow this step */
    public void transitionTo(BookingStatus newStatus) {
        if (!this.status.canTransitionTo(newStatus)) {
            throw new IllegalStateException("Invalid booking status transition: " + this.status + " to " + newStatus);
        }
        // Back from a refund that was refused, the times are the ones from before.
        if (this.status != BookingStatus.REFUND_INITIATED) {
            recordTimeOf(newStatus);
        }
        this.status = newStatus;
    }
}
