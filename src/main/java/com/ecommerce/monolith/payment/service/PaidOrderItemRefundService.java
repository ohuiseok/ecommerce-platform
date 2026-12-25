package com.ecommerce.monolith.payment.service;

import com.ecommerce.monolith.payment.client.PgClient;
import com.ecommerce.monolith.payment.entity.Refund;
import com.ecommerce.monolith.payment.repository.PaymentRepository;
import com.ecommerce.monolith.payment.repository.RefundRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 준비를 커밋한 후 트랜잭션 밖에서 PG를 호출하고 결과를 독립 저장한다. */
@Service
@RequiredArgsConstructor
public class PaidOrderItemRefundService {
    private final PaidOrderItemRefundPreparationService preparation;
    private final RefundResultService results;
    private final RefundRepository refunds;
    private final PaymentRepository payments;
    private final PgClient pgClient;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public RefundPreparationService.PreparedRefund refund(Long userId, Long paymentId,
                                                          Long orderId, Long itemId, String key) {
        var prepared = preparation.prepare(userId, paymentId, orderId, itemId, key);
        if (prepared.status() != Refund.Status.REQUESTED) return prepared;
        Refund refund = refunds.findById(prepared.refundId()).orElseThrow();
        if (refund.getAmount().signum() == 0) {
            return results.record(refund.getRefundId(), PgClient.PgResult.success("ZERO-REFUND-" + refund.getRefundId()));
        }
        var payment = payments.findById(refund.getPaymentId()).orElseThrow();
        // DB의 사용자별 키를 PG 전역에서 유일한 환불 식별자로 변환한다.
        // 호출 예외는 결과 불명이므로 REQUESTED를 유지하고 같은 PG 키로 재시도한다.
        var result = pgClient.refund(payment.getPgTransactionId(), refund.getAmount(),
                "refund:" + refund.getRefundId());
        return results.record(refund.getRefundId(), result);
    }
}
