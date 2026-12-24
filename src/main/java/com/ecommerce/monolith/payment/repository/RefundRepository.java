package com.ecommerce.monolith.payment.repository;

import com.ecommerce.monolith.payment.entity.Refund;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.Optional;
import java.math.BigDecimal;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefundRepository extends JpaRepository<Refund, Long> {
    Optional<Refund> findByUserIdAndIdempotencyKey(Long userId, String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Refund r WHERE r.refundId = :refundId")
    Optional<Refund> findByIdForUpdate(@Param("refundId") Long refundId);

    interface StatusAmount {
        Refund.Status getStatus();
        BigDecimal getAmount();
    }

    @Query("SELECT r.status AS status, SUM(r.amount) AS amount FROM Refund r WHERE r.paymentId = :paymentId GROUP BY r.status")
    java.util.List<StatusAmount> summarizeAmounts(@Param("paymentId") Long paymentId);
}
