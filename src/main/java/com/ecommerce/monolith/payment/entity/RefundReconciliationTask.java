package com.ecommerce.monolith.payment.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import java.time.LocalDateTime;

/** 실패 환불별 운영 보정 이력. 최초 실패 사유를 보존한다. */
@Entity
@Table(name = "refund_reconciliation_tasks")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RefundReconciliationTask {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long taskId;

    @Column(nullable = false, updatable = false, unique = true)
    private Long refundId;

    @Column(nullable = false, updatable = false, length = 500)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public enum Status { OPEN, RESOLVED }

    public static RefundReconciliationTask fromFailedRefund(Refund refund) {
        if (refund.getRefundId() == null || refund.getStatus() != Refund.Status.FAILED) {
            throw new IllegalArgumentException("저장된 실패 환불만 보정 작업으로 등록할 수 있습니다.");
        }
        var task = new RefundReconciliationTask();
        task.refundId = refund.getRefundId();
        task.reason = refund.getFailureReason();
        task.status = Status.OPEN;
        task.createdAt = refund.getProcessedAt();
        return task;
    }
}
