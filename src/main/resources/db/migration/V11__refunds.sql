-- One row for each time that we owe a customer money. It is saved together with the booking status, before the payment
-- provider is asked, so a slow provider or a server that stops cannot lose it.
CREATE TABLE refunds (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    booking_id UUID NOT NULL REFERENCES bookings(id),
    payment_id UUID NOT NULL REFERENCES payments(id),
    amount DECIMAL(10, 2) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    kind VARCHAR(20) NOT NULL,
    reason TEXT NOT NULL,
    requested_by UUID REFERENCES users(id),
    request_key UUID UNIQUE,
    booking_status_before booking_status NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'OPEN',
    provider_idempotency_key VARCHAR(255) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    first_sent_at TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    provider_refund_id VARCHAR(255),
    failed_provider_refund_ids TEXT[] NOT NULL DEFAULT '{}',
    last_error TEXT,
    alerted_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT chk_refund_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_refund_kind CHECK (kind IN ('ADMIN', 'LATE_PAYMENT')),
    CONSTRAINT chk_refund_status CHECK (status IN ('OPEN', 'PENDING', 'SUCCEEDED', 'REFUSED', 'NEEDS_PERSON'))
);

-- A payment is paid back once. Only after a clear no may somebody try again.
CREATE UNIQUE INDEX uq_refunds_payment ON refunds (payment_id) WHERE status <> 'REFUSED';
CREATE INDEX idx_refunds_due ON refunds (next_attempt_at) WHERE status IN ('OPEN', 'PENDING');

COMMENT ON COLUMN refunds.status IS
    'OPEN: we do not know that the payment provider has it, PENDING: the provider has accepted it, SUCCEEDED, REFUSED: a clear no, NEEDS_PERSON';
COMMENT ON COLUMN refunds.request_key IS 'Idempotency-Key of the admin who asked for it';
COMMENT ON COLUMN refunds.provider_idempotency_key IS 'The same for every call to the payment provider about this refund. Never changes.';
COMMENT ON COLUMN refunds.first_sent_at IS 'When the payment provider was first asked to pay. Providers forget the key after a while, for example Stripe after 24 hours.';
COMMENT ON COLUMN refunds.next_attempt_at IS 'When a job may work on it. Moved ahead while somebody does.';
COMMENT ON COLUMN refunds.failed_provider_refund_ids IS 'Refunds at the payment provider that came back to us. They never count as paid again.';

-- Refunds that were on their way before this table existed. They count as sent, so the payment
-- provider is asked about them first.
INSERT INTO refunds (booking_id, payment_id, amount, currency, kind, reason, requested_by, booking_status_before,
                     status, provider_idempotency_key, attempts, first_sent_at, created_at)
SELECT b.id, p.id, p.amount, p.currency,
       CASE WHEN by_admin THEN 'ADMIN' ELSE 'LATE_PAYMENT' END,
       COALESCE(CASE WHEN by_admin THEN a.reason ELSE b.system_cancellation_reason END, 'Taken over without a reason'),
       CASE WHEN by_admin THEN a.admin_user_id END,
       CASE WHEN by_admin THEN 'CONFIRMED' ELSE 'EXPIRED' END::booking_status,
       CASE WHEN b.status IN ('REFUND_REQUIRED', 'REFUND_INITIATED') THEN 'OPEN' ELSE 'NEEDS_PERSON' END,
       CASE WHEN by_admin THEN COALESCE(a.idempotency_key, 'refund-' || b.id) ELSE 'late-payment-' || b.id END,
       1, sent.at, sent.at
FROM bookings b
CROSS JOIN LATERAL (SELECT b.status IN ('REFUND_INITIATED', 'REFUND_FAILED') AS by_admin) kind
JOIN LATERAL (
    SELECT * FROM payments WHERE booking_id = b.id AND status = 'SUCCESS' ORDER BY created_at DESC LIMIT 1
) p ON TRUE
LEFT JOIN LATERAL (
    SELECT * FROM admin_audit_log
    WHERE booking_id = b.id AND action = 'REFUND' ORDER BY created_at DESC LIMIT 1
) a ON TRUE
CROSS JOIN LATERAL (
    SELECT CASE WHEN by_admin THEN COALESCE(a.created_at, b.updated_at) ELSE b.updated_at END AS at
) sent
WHERE b.status IN ('REFUND_REQUIRED', 'REFUND_INITIATED', 'REFUND_REQUIRED_MANUAL', 'REFUND_FAILED');
