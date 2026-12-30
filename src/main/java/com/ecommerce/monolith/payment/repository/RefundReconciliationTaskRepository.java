package com.ecommerce.monolith.payment.repository;

import com.ecommerce.monolith.payment.entity.RefundReconciliationTask;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface RefundReconciliationTaskRepository extends JpaRepository<RefundReconciliationTask, Long> {
    Optional<RefundReconciliationTask> findByRefundId(Long refundId);
}
