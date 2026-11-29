package com.ecommerce.monolith.order.repository;

import com.ecommerce.monolith.order.entity.OrderItemCancellation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface OrderItemCancellationRepository extends JpaRepository<OrderItemCancellation, Long> {
    Optional<OrderItemCancellation> findByUserIdAndIdempotencyKey(Long userId, String idempotencyKey);
}
