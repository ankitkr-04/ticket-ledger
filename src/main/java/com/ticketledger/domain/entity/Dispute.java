package com.ticketledger.domain.entity;

import java.math.BigDecimal;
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

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.base.BaseEntity;
import com.ticketledger.domain.enums.DisputeStatus;
import com.ticketledger.domain.enums.PaymentProvider;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A customer who asks the bank for the money back. */
@Entity
@Table(name = "disputes")
@Getter
@Setter
@NoArgsConstructor
public class Dispute extends BaseEntity {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 50)
    private PaymentProvider provider;

    @Column(name = "provider_dispute_id", nullable = false, updatable = false)
    private String providerDisputeId;

    /** Null if the provider has not named it. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payment_id")
    private @Nullable Payment payment;

    @Column(nullable = false, columnDefinition = "NUMERIC")
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    /** As the provider spells it, like {@link #providerStatus}. */
    @Column(columnDefinition = "TEXT")
    private @Nullable String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private DisputeStatus status;

    @Column(name = "provider_status", columnDefinition = "TEXT")
    private @Nullable String providerStatus;

    @Column(name = "respond_by")
    private @Nullable Instant respondBy;

    /** The provider's time, in full seconds, of the newest message that counted. */
    @Column(name = "reported_at", nullable = false)
    private Instant reportedAt;

    @Column(name = "alerted_at")
    private @Nullable Instant alertedAt;

    /** For the present deadline. */
    @Column(name = "reminded_at")
    private @Nullable Instant remindedAt;

    @Column(name = "closed_at")
    private @Nullable Instant closedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version = 0L;
}
