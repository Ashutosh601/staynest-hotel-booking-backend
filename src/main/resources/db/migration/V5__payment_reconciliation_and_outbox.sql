CREATE TABLE payment_reconciliation (
    id BIGSERIAL PRIMARY KEY,
    booking_id BIGINT NOT NULL UNIQUE REFERENCES booking(id),
    payment_session_id VARCHAR(255) NOT NULL,
    idempotency_key VARCHAR(255) NOT NULL UNIQUE,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    lease_until TIMESTAMP WITH TIME ZONE,
    provider_refund_id VARCHAR(255) UNIQUE,
    last_error VARCHAR(1000),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_payment_reconciliation_status CHECK (status IN ('PENDING', 'PROCESSING', 'SUCCEEDED', 'REVIEW')),
    CONSTRAINT ck_payment_reconciliation_attempts CHECK (attempt_count >= 0)
);
CREATE INDEX idx_payment_reconciliation_due
    ON payment_reconciliation(status, next_attempt_at, lease_until, id)
    WHERE status IN ('PENDING', 'PROCESSING');

CREATE TABLE outbox_event (
    event_id UUID PRIMARY KEY,
    aggregate_type VARCHAR(80) NOT NULL,
    aggregate_id VARCHAR(120) NOT NULL,
    event_type VARCHAR(120) NOT NULL,
    payload TEXT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    available_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    attempts INTEGER NOT NULL DEFAULT 0,
    lease_until TIMESTAMP WITH TIME ZONE,
    published_at TIMESTAMP WITH TIME ZONE,
    last_error VARCHAR(1000),
    CONSTRAINT ck_outbox_attempts CHECK (attempts >= 0)
);
CREATE INDEX idx_outbox_event_due ON outbox_event(available_at, event_id)
    WHERE published_at IS NULL;

INSERT INTO payment_reconciliation (booking_id, payment_session_id, idempotency_key, status, next_attempt_at)
SELECT id, payment_session_id, 'staynest-refund-' || id, 'PENDING', CURRENT_TIMESTAMP
FROM booking
WHERE booking_status = 'REFUND_PENDING'
  AND payment_session_id IS NOT NULL
  AND payment_session_id <> ''
ON CONFLICT (booking_id) DO NOTHING;
