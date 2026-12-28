-- A payment is opened at the provider before the customer can pay, and it is closed or asked about until no money can
-- come from it any more. If one of the two unique constraints fails, a payment exists twice, and a person has to look.
DROP INDEX idx_payments_provider_id;
ALTER TABLE payments
    ADD CONSTRAINT uq_payments_provider_transaction UNIQUE (provider, provider_transaction_id),
    ADD CONSTRAINT uq_payments_booking_attempt UNIQUE (booking_id, attempt_number),
    ADD COLUMN opened_at TIMESTAMPTZ,
    ADD COLUMN closed_at TIMESTAMPTZ,
    ADD COLUMN next_check_at TIMESTAMPTZ NOT NULL DEFAULT NOW();

CREATE INDEX idx_payments_next_check ON payments (next_check_at)
WHERE provider_transaction_id IS NOT NULL AND closed_at IS NULL AND status IN ('PENDING', 'FAILED');

COMMENT ON COLUMN payments.attempt_number IS
    '1: the payment that we opened for the booking. Higher: another charge for the same booking, which is paid back.';
COMMENT ON COLUMN payments.opened_at IS
    'Our time when the customer first opened the payment. Opening it again does not change it. NULL for a second charge.';
COMMENT ON COLUMN payments.closed_at IS
    'When the payment provider said that no money can come from this payment any more. NULL: it could still be paid, also if the status is FAILED.';
COMMENT ON COLUMN payments.next_check_at IS
    'When a job may ask the payment provider again. Only used after the hold has ended and until the payment is paid or closed.';
COMMENT ON COLUMN payments.provider_captured_at IS 'The time of the payment provider. In rows from before V13 it is our own.';
COMMENT ON COLUMN payments.method IS 'As the payment provider names it, for example card';

ALTER TABLE refunds
    DROP CONSTRAINT chk_refund_kind,
    ADD CONSTRAINT chk_refund_kind CHECK (kind IN ('ADMIN', 'LATE_PAYMENT', 'DUPLICATE_PAYMENT'));
COMMENT ON COLUMN refunds.kind IS
    'ADMIN: of a valid ticket, LATE_PAYMENT: the customer got no ticket, DUPLICATE_PAYMENT: a second charge, which changes neither the booking nor its seats';

-- Each time that a customer tried to pay, for numbers about success and failure. Holds no card and no customer data.
CREATE TABLE payment_attempts (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    payment_id UUID NOT NULL REFERENCES payments(id),
    provider VARCHAR(50) NOT NULL,
    provider_attempt_id VARCHAR(255),
    method VARCHAR(50),
    result VARCHAR(20) NOT NULL,
    failure_code VARCHAR(255),
    fault VARCHAR(20),
    occurred_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_payment_attempts_provider_attempt UNIQUE (provider, provider_attempt_id),
    CONSTRAINT chk_payment_attempt_result CHECK (result IN ('SUCCEEDED', 'FAILED')),
    CONSTRAINT chk_payment_attempt_fault CHECK (fault IN ('CUSTOMER', 'BANK', 'SYSTEM', 'UNKNOWN')),
    CONSTRAINT chk_payment_attempt_failure CHECK ((result = 'FAILED') = (fault IS NOT NULL))
);

CREATE INDEX idx_payment_attempts_payment ON payment_attempts (payment_id);

COMMENT ON COLUMN payment_attempts.provider_attempt_id IS
    'The ID of this try at the payment provider. NULL if it has none, for example when the customer failed the check of the bank.';
COMMENT ON COLUMN payment_attempts.failure_code IS 'As the payment provider names it';
COMMENT ON COLUMN payment_attempts.fault IS 'Who caused the failure, as far as the code tells. NULL if the try succeeded.';
COMMENT ON COLUMN payment_attempts.occurred_at IS 'The time of the payment provider. NULL if it did not say. created_at is our time.';
