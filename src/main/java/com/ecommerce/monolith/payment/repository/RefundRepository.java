package com.ecommerce.monolith.payment.repository;

import com.ecommerce.monolith.payment.entity.Refund;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface RefundRepository extends JpaRepository<Refund, Long> {
    Optional<Refund> findByUserIdAndIdempotencyKey(Long userId, String idempotencyKey);
}
