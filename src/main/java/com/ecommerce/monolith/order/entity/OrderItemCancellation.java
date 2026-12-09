package com.ecommerce.monolith.order.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

@Entity
@Table(name = "order_item_cancellations", uniqueConstraints = @UniqueConstraint(
        name = "uk_order_item_cancellations_user_key", columnNames = {"user_id", "idempotency_key"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderItemCancellation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long cancellationId;

    @Version
    private Long version;

    @Column(nullable = false, updatable = false)
    private Long userId;

    @Column(nullable = false, updatable = false)
    private Long orderId;

    @Column(nullable = false, updatable = false)
    private Long orderItemId;

    @Column(nullable = false, updatable = false, length = 100)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(nullable = false, updatable = false)
    private LocalDateTime requestedAt;

    private LocalDateTime processedAt;

    @Column(length = 500)
    private String failureReason;

    public enum Status { REQUESTED, COMPLETED, FAILED }

    public static OrderItemCancellation requested(Long userId, Long orderId, Long orderItemId, String key) {
        if (userId == null || orderId == null || orderItemId == null
                || userId <= 0 || orderId <= 0 || orderItemId <= 0
                || key == null || key.isBlank() || key.length() > 100) {
            throw new IllegalArgumentException("유효한 사용자·주문·라인 ID와 100자 이하 요청 키가 필요합니다.");
        }
        OrderItemCancellation request = new OrderItemCancellation();
        request.userId = userId;
        request.orderId = orderId;
        request.orderItemId = orderItemId;
        request.idempotencyKey = key;
        request.status = Status.REQUESTED;
        request.requestedAt = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
        return request;
    }

    public boolean matchesTarget(Long orderId, Long orderItemId) {
        return this.orderId.equals(orderId) && this.orderItemId.equals(orderItemId);
    }

    public void complete() {
        finish(Status.COMPLETED, null);
    }

    public void fail(String reason) {
        if (reason == null || reason.isBlank() || reason.length() > 500) {
            throw new IllegalArgumentException("500자 이하 실패 사유가 필요합니다.");
        }
        finish(Status.FAILED, reason);
    }

    private void finish(Status target, String reason) {
        if (status == target) {
            return;
        }
        if (status != Status.REQUESTED) {
            throw new IllegalStateException("이미 처리된 취소 요청의 결과를 변경할 수 없습니다.");
        }
        status = target;
        failureReason = reason;
        processedAt = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
    }
}
