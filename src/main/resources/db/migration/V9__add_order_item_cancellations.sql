CREATE TABLE order_item_cancellations (
    cancellation_id BIGSERIAL PRIMARY KEY,
    version BIGINT NOT NULL DEFAULT 0,
    user_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    order_item_id BIGINT NOT NULL,
    idempotency_key VARCHAR(100) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'REQUESTED',
    requested_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    processed_at TIMESTAMP,
    failure_reason VARCHAR(500),
    CONSTRAINT uk_order_item_cancellations_user_key UNIQUE (user_id, idempotency_key),
    CONSTRAINT ck_order_item_cancellations_status CHECK (status IN ('REQUESTED', 'COMPLETED', 'FAILED'))
);
