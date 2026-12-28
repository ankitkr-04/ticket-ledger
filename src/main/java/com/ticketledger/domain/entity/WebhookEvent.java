package com.ticketledger.domain.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.WebhookResult;

import lombok.Getter;
import lombok.NoArgsConstructor;

/** A message from a payment provider that is done. Holds no customer data and not the message itself. */
@Entity
@Table(name = "webhook_events")
@Getter
@NoArgsConstructor
public class WebhookEvent {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private PaymentProvider provider;

    @Column(name = "event_id", nullable = false)
    private String eventId;

    @Column(nullable = false)
    private String type;

    /** The ID of the payment or refund at the provider. */
    @Column
    private @Nullable String reference;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private WebhookResult result;
}
