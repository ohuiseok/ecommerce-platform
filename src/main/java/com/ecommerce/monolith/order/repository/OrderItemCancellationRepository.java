package com.ecommerce.monolith.order.repository;

import com.ecommerce.monolith.order.entity.OrderItemCancellation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface OrderItemCancellationRepository extends JpaRepository<OrderItemCancellation, Long> {
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtext(:lockKey))", nativeQuery = true)
    Integer lockIdempotencyKey(@Param("lockKey") String lockKey);

    Optional<OrderItemCancellation> findByUserIdAndIdempotencyKey(Long userId, String idempotencyKey);
}
