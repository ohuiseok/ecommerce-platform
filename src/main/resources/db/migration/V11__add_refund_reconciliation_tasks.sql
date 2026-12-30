CREATE TABLE refund_reconciliation_tasks (
    task_id BIGSERIAL PRIMARY KEY,
    refund_id BIGINT NOT NULL,
    reason VARCHAR(500) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'OPEN',
    created_at TIMESTAMP NOT NULL,
    CONSTRAINT uk_refund_reconciliation_tasks_refund UNIQUE (refund_id),
    CONSTRAINT fk_refund_reconciliation_tasks_refund FOREIGN KEY (refund_id) REFERENCES refunds (refund_id),
    CONSTRAINT ck_refund_reconciliation_tasks_status CHECK (status IN ('OPEN', 'RESOLVED'))
);

INSERT INTO refund_reconciliation_tasks (refund_id, reason, status, created_at)
SELECT refund_id, failure_reason, 'OPEN', processed_at FROM refunds WHERE status = 'FAILED';
