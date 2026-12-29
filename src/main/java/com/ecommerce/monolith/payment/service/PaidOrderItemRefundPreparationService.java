package com.ecommerce.monolith.payment.service;

import com.ecommerce.monolith.order.service.OrderItemPaidCancellationTargetLoader;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 주문 자격과 결제 잔액을 같은 트랜잭션에서 검증하여 환불을 준비한다. */
@Service
@RequiredArgsConstructor
public class PaidOrderItemRefundPreparationService {
    private final OrderItemPaidCancellationTargetLoader targets;
    private final RefundPreparationService refunds;
    private final com.ecommerce.monolith.payment.repository.RefundRepository history;

    @Transactional
    public RefundPreparationService.PreparedRefund prepare(Long userId, Long paymentId,
                                                           Long orderId, Long itemId, String key) {
        var existing = history.findByUserIdAndIdempotencyKey(userId, key);
        if (existing.isPresent()) {
            var refund = existing.get();
            // 종결된 라인의 재요청도 사용자와 대상이 같은 경우에만 재현한다.
            return refunds.prepare(userId, paymentId, orderId, itemId, refund.getAmount(), key);
        }
        var target = targets.load(userId, orderId, itemId);
        return refunds.prepare(userId, paymentId, orderId, itemId, target.refundAmount(), key);
    }
}
