package com.ticketledger.domain.entity;

import java.time.Instant;

import jakarta.persistence.*;

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.base.BaseEntity;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.enums.AdminLogStatus;
import com.ticketledger.domain.enums.PaymentProvider;

import lombok.*;

/** What an admin, or the system in their place, did to a booking or showtime, and how it ended. */
@Entity
@Table(name = "admin_audit_log")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AdminAuditLog extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "booking_id")
    private @Nullable Booking booking;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "showtime_id")
    private @Nullable Showtime showtime;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "theater_id")
    private @Nullable Theater theater;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "admin_user_id", nullable = false)
    private User adminUser;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private AdminLogAction action;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private AdminLogStatus status;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String reason;

    @Column(name = "idempotency_key", length = 64)
    private @Nullable String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "provider", length = 50)
    private @Nullable PaymentProvider provider;

    @Column(name = "provider_refund_id", length = 100)
    private @Nullable String providerRefundId;

    @Column(name = "completed_at")
    private @Nullable Instant completedAt;

    public void markCompleted(PaymentProvider provider, String providerRefundId) {
        this.status = AdminLogStatus.COMPLETED;
        this.completedAt = Instant.now();
        this.provider = provider;
        this.providerRefundId = providerRefundId;
    }

    public void markFailed() {
        this.status = AdminLogStatus.FAILED;
        this.completedAt = Instant.now();
    }

    public boolean hasTarget() {
        return booking != null || showtime != null || theater != null;
    }
}
