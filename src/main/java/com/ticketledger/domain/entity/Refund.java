package com.ticketledger.domain.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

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
import com.ticketledger.domain.enums.RefundKind;
import com.ticketledger.domain.enums.RefundStatus;
import com.ticketledger.domain.enums.SettlementMethod;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Money that we owe a customer, from the moment we know it until they have it. */
@Entity
@Table(name = "refunds")
@Getter
@Setter
@NoArgsConstructor
public class Refund extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "booking_id", nullable = false)
    private Booking booking;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payment_id", nullable = false)
    private Payment payment;

    /** The one of the show, so that the list of a theatre finds its refunds without all the bookings. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "theater_id", nullable = false, updatable = false)
    private Theater theater;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RefundKind kind;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String reason;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "requested_by")
    private @Nullable User requestedBy;

    /** The Idempotency-Key of the admin. */
    @Column(name = "request_key")
    private @Nullable UUID requestKey;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(name = "booking_status_before", nullable = false, columnDefinition = "booking_status")
    private BookingStatus bookingStatusBefore;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RefundStatus status = RefundStatus.OPEN;

    /** Never changes: with a new key, Stripe could pay a second time. */
    @Column(name = "provider_idempotency_key", nullable = false, updatable = false)
    private String providerIdempotencyKey;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "first_sent_at")
    private @Nullable Instant firstSentAt;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "provider_refund_id")
    private @Nullable String providerRefundId;

    /** Kept, because Stripe can still send us an older "succeeded" for a refund that has failed since. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "failed_provider_refund_ids", nullable = false, columnDefinition = "text[]")
    private List<String> failedProviderRefundIds = new ArrayList<>();

    @Column(name = "last_error", columnDefinition = "TEXT")
    private @Nullable String lastError;

    @Column(name = "alerted_at")
    private @Nullable Instant alertedAt;

    @Column(name = "finished_at")
    private @Nullable Instant finishedAt;

    /** Who paid the customer back outside of our program. Null, like the next two, if nobody had to. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "settled_by")
    private @Nullable User settledBy;

    @Column(name = "settled_at")
    private @Nullable Instant settledAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "settled_how", length = 30)
    private @Nullable SettlementMethod settledHow;

    /** Names the payment, for example at the bank. */
    @Column(name = "settled_reference")
    private @Nullable String settledReference;

    /** While it needs a person: what is still owed. Settled: what that person had to pay. Null: the whole amount. */
    @Column(name = "left_to_pay", precision = 10, scale = 2)
    private @Nullable BigDecimal leftToPay;

    /** Past the provider, also before it was opened again. */
    @Column(name = "paid_by_hand", nullable = false, precision = 10, scale = 2)
    private BigDecimal paidByHand = BigDecimal.ZERO;

    /** The part of a finished one that the customer has through disputes. */
    @Column(name = "through_bank", precision = 10, scale = 2)
    private @Nullable BigDecimal throughBank;

    /** When to ask the provider whether it has really paid. Null if that is not needed or not any more. */
    @Column(name = "look_again_at")
    private @Nullable Instant lookAgainAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version = 0L;

    public BigDecimal requireLeftToPay() {
        return leftToPay == null ? amount : leftToPay;
    }

    public boolean isInProgress() {
        return status == RefundStatus.OPEN || status == RefundStatus.PENDING;
    }

    public boolean hasFailed(String providerRefundId) {
        return failedProviderRefundIds.contains(providerRefundId);
    }
}
