package com.ecommerce.monolith.payment.client;

import com.ecommerce.monolith.payment.entity.Payment;

import java.math.BigDecimal;

public interface PgClient {

    PgResult charge(BigDecimal amount, Payment.PaymentMethod method, String cardNumber);

    /** 승인 거래를 환불하며, 동일 키·거래·금액의 재요청은 최초 결과를 반환한다. */
    PgResult refund(String transactionId, BigDecimal amount, String idempotencyKey);

    record PgResult(boolean success, String transactionId, String failureReason) {
        public static PgResult success(String transactionId) {
            return new PgResult(true, transactionId, null);
        }

        public static PgResult failure(String reason) {
            return new PgResult(false, null, reason);
        }
    }
}
