package com.ecommerce.monolith.payment.repository;

import com.ecommerce.monolith.payment.entity.Refund;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.math.BigDecimal;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefundRepository extends JpaRepository<Refund, Long> {
    Optional<Refund> findByUserIdAndIdempotencyKey(Long userId, String idempotencyKey);
    interface StatusAmount {
        Refund.Status getStatus();
        BigDecimal getAmount();
    }

    @Query("SELECT r.status AS status, SUM(r.amount) AS amount FROM Refund r WHERE r.paymentId = :paymentId GROUP BY r.status")
    java.util.List<StatusAmount> summarizeAmounts(@Param("paymentId") Long paymentId);
}
