package com.ecommerce.monolith.payment.service;

import com.ecommerce.monolith.payment.client.PgClient;
import com.ecommerce.monolith.order.service.OrderRefundAccumulationService;
import com.ecommerce.monolith.payment.entity.Refund;
import com.ecommerce.monolith.payment.entity.RefundReconciliationTask;
import com.ecommerce.monolith.payment.repository.RefundReconciliationTaskRepository;
import com.ecommerce.monolith.payment.repository.RefundRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 외부 PG 호출이 끝난 뒤 독립된 트랜잭션으로 결과를 기록한다. */
@Service
@RequiredArgsConstructor
public class RefundResultService {
    private final RefundRepository refunds;
    private final OrderRefundAccumulationService orderRefunds;
    private final RefundReconciliationTaskRepository reconciliationTasks;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public RefundPreparationService.PreparedRefund record(Long refundId, PgClient.PgResult result) {
        if (result == null) throw new IllegalArgumentException("PG 환불 결과가 필요합니다.");
        Refund refund = refunds.findByIdForUpdate(refundId).orElseThrow(
                () -> new IllegalArgumentException("환불 정보를 찾을 수 없습니다."));
        boolean firstResult = refund.getStatus() == Refund.Status.REQUESTED;
        if (result.success()) {
            refund.complete(result.transactionId());
            if (firstResult) {
                orderRefunds.accumulate(refund.getOrderId(), refund.getOrderItemId(), refund.getAmount());
            }
        } else {
            refund.fail(result.failureReason());
            if (firstResult) {
                reconciliationTasks.save(RefundReconciliationTask.fromFailedRefund(refund));
            }
        }
        return new RefundPreparationService.PreparedRefund(refund.getRefundId(), refund.getStatus());
    }
}
