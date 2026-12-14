CREATE TABLE refunds (
    refund_id BIGSERIAL PRIMARY KEY,
    version BIGINT NOT NULL DEFAULT 0,
    user_id BIGINT NOT NULL,
    payment_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    order_item_id BIGINT NOT NULL,
    amount NUMERIC(10, 2) NOT NULL,
    idempotency_key VARCHAR(100) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'REQUESTED',
    requested_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    processed_at TIMESTAMP,
    pg_refund_id VARCHAR(100),
    failure_reason VARCHAR(500),
    CONSTRAINT uk_refunds_user_key UNIQUE (user_id, idempotency_key),
    CONSTRAINT ck_refunds_amount_non_negative CHECK (amount >= 0),
    CONSTRAINT ck_refunds_status CHECK (status IN ('REQUESTED', 'COMPLETED', 'FAILED'))
);
CREATE INDEX idx_refunds_payment_id ON refunds (payment_id);
