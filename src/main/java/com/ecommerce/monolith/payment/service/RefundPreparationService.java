package com.ecommerce.monolith.payment.service;

import com.ecommerce.monolith.payment.entity.Payment;
import com.ecommerce.monolith.payment.entity.Refund;
import com.ecommerce.monolith.payment.repository.PaymentRepository;
import com.ecommerce.monolith.payment.repository.RefundRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

/** PG 호출 전에 환불 금액을 확보하는 결제 모듈 내부 진입점. */
@Service
@RequiredArgsConstructor
public class RefundPreparationService {
    private final PaymentRepository payments;
    private final RefundRepository refunds;

    public record PreparedRefund(Long refundId, Refund.Status status) {}
    public record Balance(BigDecimal refundedAmount, BigDecimal pendingAmount, BigDecimal availableAmount) {}

    @Transactional
    public PreparedRefund prepare(Long userId, Long paymentId, Long orderId, Long itemId,
                                  BigDecimal amount, String key) {
        Refund request = Refund.requested(userId, paymentId, orderId, itemId, amount, key);
        payments.lockIdempotencyKey("refund:" + userId + ":" + key);
        var existing = refunds.findByUserIdAndIdempotencyKey(userId, key);
        if (existing.isPresent()) {
            Refund refund = existing.get();
            if (!refund.matchesRequest(paymentId, orderId, itemId, amount)) {
                throw new IllegalArgumentException("다른 환불 요청에 사용된 키입니다.");
            }
            return new PreparedRefund(refund.getRefundId(), refund.getStatus());
        }
        Payment payment = payments.findByIdForUpdate(paymentId).orElseThrow(
                () -> new IllegalArgumentException("결제 정보를 찾을 수 없습니다."));
        if (!payment.getUserId().equals(userId) || !payment.getOrderId().equals(orderId)
                || payment.getStatus() != Payment.PaymentStatus.COMPLETED) {
            throw new IllegalArgumentException("환불 가능한 결제가 아닙니다.");
        }
        if (amount.compareTo(balance(payment).availableAmount()) > 0) {
            throw new IllegalArgumentException("환불 가능 잔액을 초과했습니다.");
        }
        Refund saved = refunds.saveAndFlush(request);
        return new PreparedRefund(saved.getRefundId(), saved.getStatus());
    }

    @Transactional(readOnly = true)
    public Balance getBalance(Long paymentId) {
        return balance(payments.findById(paymentId).orElseThrow(
                () -> new IllegalArgumentException("결제 정보를 찾을 수 없습니다.")));
    }

    private Balance balance(Payment payment) {
        BigDecimal completed = BigDecimal.ZERO;
        BigDecimal pending = BigDecimal.ZERO;
        // 하나의 DB 스냅샷으로 집계해 처리 중→성공 전환 사이의 누락을 막는다.
        for (var summary : refunds.summarizeAmounts(payment.getPaymentId())) {
            if (summary.getStatus() == Refund.Status.COMPLETED) completed = summary.getAmount();
            if (summary.getStatus() == Refund.Status.REQUESTED) pending = summary.getAmount();
        }
        BigDecimal available = payment.getStatus() == Payment.PaymentStatus.COMPLETED
                ? payment.getAmount().subtract(completed).subtract(pending) : BigDecimal.ZERO;
        return new Balance(completed, pending, available.max(BigDecimal.ZERO));
    }
}
