package com.ticketledger.domain.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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
import com.ticketledger.domain.enums.GatewayStatus;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.PaymentStatus;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "payments")
@Getter
@Setter
@NoArgsConstructor
public class Payment extends BaseEntity {

    /** The payment that we open for the booking. A higher number is another charge for the same booking. */
    public static final int OPENED_BY_US = 1;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "booking_id", nullable = false)
    private Booking booking;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    @Column(length = 3)
    private String currency = "USD";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private PaymentProvider provider;

    @Column(length = 50)
    private @Nullable String method;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(columnDefinition = "payment_status")
    private PaymentStatus status = PaymentStatus.PENDING;

    @Column(name = "provider_transaction_id", length = 255)
    private @Nullable String providerTransactionId;

    @Column(name = "provider_refund_id")
    private @Nullable String providerRefundId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "provider_response", columnDefinition = "jsonb")
    private @Nullable Map<String, Object> providerResponse;

    @Column(name = "provider_captured_at")
    private @Nullable Instant providerCapturedAt;

    @Column(name = "attempt_number", nullable = false)
    private Integer attemptNumber = OPENED_BY_US;

    /** Set once, together with the ID of the provider. */
    @Column(name = "opened_at")
    private @Nullable Instant openedAt;

    /** Without it the payment could still be paid, also if its status is FAILED. */
    @Column(name = "closed_at")
    private @Nullable Instant closedAt;

    @Column(name = "next_check_at", nullable = false)
    private Instant nextCheckAt = Instant.now();

    /** Refunds at the provider that a person was told about, each with its state, so that nobody is told twice. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "alerted_refunds", nullable = false, columnDefinition = "text[]")
    private List<String> alertedRefunds = new ArrayList<>();

    @Version
    @Column(name = "version", nullable = false)
    private Long version = 0L;

    /** @return false if a person knows about this refund in this state already */
    public boolean noteAlert(String providerRefundId, GatewayStatus state) {
        String entry = providerRefundId + " " + state;
        if (alertedRefunds.contains(entry)) {
            return false;
        }
        List<String> alerted = new ArrayList<>(alertedRefunds);
        alerted.add(entry);
        alertedRefunds = alerted;
        return true;
    }

    /** After FAILED the customer can still try again. */
    public boolean isUnpaid() {
        return status == PaymentStatus.PENDING || status == PaymentStatus.FAILED;
    }

    /** Set once the payment is opened at the provider. Without it there is nothing to ask the provider about. */
    public String requireProviderTransactionId() {
        if (providerTransactionId == null) {
            throw new IllegalStateException("Payment " + getId() + " has no provider transaction");
        }
        return providerTransactionId;
    }
}
