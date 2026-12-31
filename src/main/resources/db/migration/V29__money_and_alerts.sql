-- ---------- Disputes ----------

-- A customer asks the bank for the money back. One payment can have several. We only watch: the ticket stays valid.
CREATE TABLE disputes (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    provider VARCHAR(50) NOT NULL,
    provider_dispute_id VARCHAR(255) NOT NULL,
    payment_id UUID REFERENCES payments(id),
    amount NUMERIC NOT NULL,
    currency VARCHAR(3) NOT NULL,
    reason TEXT,
    status VARCHAR(30) NOT NULL,
    provider_status TEXT,
    respond_by TIMESTAMPTZ,
    reported_at TIMESTAMPTZ NOT NULL,
    alerted_at TIMESTAMPTZ,
    reminded_at TIMESTAMPTZ,
    closed_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_disputes_provider UNIQUE (provider, provider_dispute_id),
    CONSTRAINT chk_dispute_status CHECK (status IN (
        'INQUIRY_NEEDS_RESPONSE', 'INQUIRY_UNDER_REVIEW', 'INQUIRY_CLOSED', 'NEEDS_RESPONSE', 'UNDER_REVIEW',
        'APPEAL_NEEDS_RESPONSE', 'APPEAL_UNDER_REVIEW', 'UNKNOWN', 'PREVENTED', 'LOST', 'WON'))
);

CREATE INDEX idx_disputes_payment ON disputes (payment_id);
CREATE INDEX idx_disputes_open ON disputes (id) WHERE closed_at IS NULL;

COMMENT ON COLUMN disputes.payment_id IS 'NULL: the payment provider has not named the payment';
COMMENT ON COLUMN disputes.amount IS
    'What the customer disputes. Can be more or less than the payment and in another currency, also one with three decimals.';
COMMENT ON COLUMN disputes.reason IS 'As the payment provider spells it';
COMMENT ON COLUMN disputes.provider_status IS 'As the payment provider spells it. Says more than our status only if that is UNKNOWN.';
COMMENT ON COLUMN disputes.respond_by IS 'Without an answer until then, the money is lost';
COMMENT ON COLUMN disputes.reported_at IS
    'The time of the payment provider in the newest message that counted. Messages can come in any order.';
COMMENT ON COLUMN disputes.reminded_at IS 'For the present deadline. NULL again when that changes.';
COMMENT ON COLUMN disputes.closed_at IS 'NULL while it is open, also again after an appeal';

COMMENT ON COLUMN webhook_events.reference IS
    'The ID of the payment, refund or dispute at the payment provider. NULL if the message could not be read or is about something else.';

-- ---------- Refunds ----------

ALTER TABLE refunds
    DROP CONSTRAINT chk_refund_settled_how,
    ADD CONSTRAINT chk_refund_settled_how CHECK (
        settled_how IN ('BANK_TRANSFER', 'CASH', 'PROVIDER_DASHBOARD', 'DISPUTE', 'OTHER')),
    ADD COLUMN left_to_pay DECIMAL(10, 2) CHECK (left_to_pay >= 0),
    ADD COLUMN paid_by_hand DECIMAL(10, 2) NOT NULL DEFAULT 0,
    ADD COLUMN through_bank DECIMAL(10, 2),
    ADD COLUMN look_again_at TIMESTAMPTZ;

COMMENT ON COLUMN refunds.settled_by IS 'Who closed it by hand. NULL: nobody had to';
COMMENT ON COLUMN refunds.left_to_pay IS
    'While a person is needed: what is still owed, counted anew with each message. Settled: what was left for that person to pay. NULL: the whole amount.';
COMMENT ON COLUMN refunds.paid_by_hand IS 'What people have paid past the provider, also before the refund was opened again';
COMMENT ON COLUMN refunds.through_bank IS
    'The part of a finished refund that the customer has through disputes. We owe it if those are won after all.';
COMMENT ON COLUMN refunds.look_again_at IS
    'When we ask the provider once more about a refund that it has paid, because it can still fail. NULL: no more.';

-- Nobody has looked at the older ones yet. Spread over a week, or the first runs would do nothing but ask.
UPDATE refunds
SET look_again_at = GREATEST(finished_at + INTERVAL '7 days', NOW() + random() * INTERVAL '7 days')
WHERE status = 'SUCCEEDED' AND provider_refund_id IS NOT NULL AND settled_at IS NULL;

CREATE INDEX idx_refunds_look_again ON refunds (look_again_at) WHERE look_again_at IS NOT NULL;

ALTER TABLE payments ADD COLUMN known_refunds TEXT[] NOT NULL DEFAULT '{}';

COMMENT ON COLUMN payments.known_refunds IS
    'Refunds at the payment provider that we have counted or told a person about, each with its state and amount: "re_1 SUCCEEDED 100.00"';

-- ---------- Codes ----------

ALTER TABLE login_attempts
    DROP CONSTRAINT chk_login_attempt_kind,
    ADD CONSTRAINT chk_login_attempt_kind CHECK (kind IN (
        'ACCOUNT_AND_ADDRESS', 'ACCOUNT', 'ADDRESS', 'CODE_ADDRESS', 'CODE_EMAIL_AND_ADDRESS', 'CODE_EMAIL',
        'CODE_WIDE_NETWORK', 'CODE_FROM_RESERVE', 'SECOND_FACTOR', 'NONCE_ADDRESS', 'ACCOUNT_MAIL'));
