package com.ecommerce.monolith.order.service;

import com.ecommerce.monolith.common.exception.BusinessException;
import com.ecommerce.monolith.common.exception.ErrorCode;
import com.ecommerce.monolith.order.entity.OrderItemCancellation;
import com.ecommerce.monolith.order.repository.OrderItemCancellationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OrderItemCancellationPreparationService {
    private final OrderItemCancellationRepository repository;
    private final OrderItemCancellationTargetLoader targetLoader;

    /** 실제 취소 처리와 같은 트랜잭션에서 호출해야 한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public OrderItemCancellation prepare(Long userId, Long orderId, Long itemId, String key) {
        var candidate = OrderItemCancellation.requested(userId, orderId, itemId, key);
        repository.lockIdempotencyKey("order-item-cancellation:" + userId + ":" + key);
        var existing = repository.findByUserIdAndIdempotencyKey(userId, key);
        if (existing.isPresent()) {
            var cancellation = existing.get();
            if (!cancellation.matchesTarget(orderId, itemId)) {
                throw new BusinessException(ErrorCode.ORDER_CANCELLATION_KEY_CONFLICT);
            }
            return cancellation;
        }
        targetLoader.load(userId, orderId, itemId);
        return repository.save(candidate);
    }
}
