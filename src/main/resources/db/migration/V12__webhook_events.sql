-- Every message from a payment provider that we have dealt with. The row is saved together with what the message
-- changed, so a message that is here is done, and a repeat of it changes nothing.
CREATE TABLE webhook_events (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    provider VARCHAR(50) NOT NULL,
    event_id VARCHAR(255) NOT NULL,
    type VARCHAR(255) NOT NULL,
    reference VARCHAR(255),
    occurred_at TIMESTAMPTZ NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    result VARCHAR(20) NOT NULL,

    CONSTRAINT uq_webhook_events_event UNIQUE (provider, event_id),
    CONSTRAINT chk_webhook_event_result CHECK (result IN ('PROCESSED', 'IGNORED', 'NEEDS_PERSON'))
);

CREATE INDEX idx_webhook_events_reference ON webhook_events (reference);

COMMENT ON COLUMN webhook_events.event_id IS 'The ID that the payment provider gave to the message';
COMMENT ON COLUMN webhook_events.reference IS
    'The ID of the payment or refund at the payment provider. NULL if the message could not be read or is about something else.';
COMMENT ON COLUMN webhook_events.occurred_at IS 'The time of the payment provider';
COMMENT ON COLUMN webhook_events.result IS
    'PROCESSED, IGNORED: does not concern us, NEEDS_PERSON: an alert was sent. Never changes afterwards.';
