package com.ecommerce.monolith.payment.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

@Entity
@Table(name = "refunds", uniqueConstraints = @UniqueConstraint(
        name = "uk_refunds_user_key", columnNames = {"user_id", "idempotency_key"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Refund {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long refundId;

    @Version
    private Long version;

    @Column(nullable = false, updatable = false)
    private Long userId;

    @Column(nullable = false, updatable = false)
    private Long paymentId;

    @Column(nullable = false, updatable = false)
    private Long orderId;

    @Column(nullable = false, updatable = false)
    private Long orderItemId;

    @Column(nullable = false, updatable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, updatable = false, length = 100)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(nullable = false, updatable = false)
    private LocalDateTime requestedAt;

    private LocalDateTime processedAt;

    @Column(length = 100)
    private String pgRefundId;

    @Column(length = 500)
    private String failureReason;

    public enum Status { REQUESTED, COMPLETED, FAILED }

    public static Refund requested(Long userId, Long paymentId, Long orderId, Long orderItemId,
                                   BigDecimal amount, String key) {
        if (!positive(userId) || !positive(paymentId) || !positive(orderId) || !positive(orderItemId)
                || key == null || key.isBlank() || key.length() > 100
                || amount == null || amount.signum() < 0) {
            throw new IllegalArgumentException("유효한 환불 대상·금액과 100자 이하 요청 키가 필요합니다.");
        }
        BigDecimal normalized;
        try {
            normalized = amount.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("환불 금액은 소수 둘째 자리까지 저장할 수 있습니다.", exception);
        }
        if (normalized.precision() > 10) {
            throw new IllegalArgumentException("환불 금액이 저장 범위를 초과합니다.");
        }
        Refund refund = new Refund();
        refund.userId = userId;
        refund.paymentId = paymentId;
        refund.orderId = orderId;
        refund.orderItemId = orderItemId;
        refund.amount = normalized;
        refund.idempotencyKey = key;
        refund.status = Status.REQUESTED;
        refund.requestedAt = now();
        return refund;
    }

    public boolean matchesRequest(Long paymentId, Long orderId, Long orderItemId, BigDecimal amount) {
        return this.paymentId.equals(paymentId) && this.orderId.equals(orderId)
                && this.orderItemId.equals(orderItemId) && amount != null && this.amount.compareTo(amount) == 0;
    }

    public void complete(String pgRefundId) {
        if (pgRefundId == null || pgRefundId.isBlank() || pgRefundId.length() > 100) {
            throw new IllegalArgumentException("100자 이하 PG 환불 식별자가 필요합니다.");
        }
        if (finish(Status.COMPLETED)) this.pgRefundId = pgRefundId;
    }

    public void fail(String reason) {
        if (reason == null || reason.isBlank() || reason.length() > 500) {
            throw new IllegalArgumentException("500자 이하 실패 사유가 필요합니다.");
        }
        if (finish(Status.FAILED)) failureReason = reason;
    }

    private boolean finish(Status target) {
        if (status == target) return false;
        if (status != Status.REQUESTED) {
            throw new IllegalStateException("이미 처리된 환불 결과를 변경할 수 없습니다.");
        }
        status = target;
        processedAt = now();
        return true;
    }

    private static boolean positive(Long id) { return id != null && id > 0; }
    private static LocalDateTime now() { return LocalDateTime.now().truncatedTo(ChronoUnit.MICROS); }
}
