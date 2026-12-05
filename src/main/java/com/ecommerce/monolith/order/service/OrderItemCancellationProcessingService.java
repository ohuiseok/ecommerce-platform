package com.ecommerce.monolith.order.service;

import com.ecommerce.monolith.order.entity.OrderItem;
import com.ecommerce.monolith.order.entity.OrderItemCancellation;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OrderItemCancellationProcessingService {
    private final OrderItemCancellationPreparationService preparationService;
    private final OrderItemCancellationTargetLoader targetLoader;

    /** 재고·주문·쿠폰 복구를 담당할 상위 취소 트랜잭션에서 호출하는 라인 상태 처리 단계다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public OrderItemCancellation process(Long userId, Long orderId, Long itemId, String key) {
        var cancellation = preparationService.prepare(userId, orderId, itemId, key);
        if (cancellation.getStatus() != OrderItemCancellation.Status.REQUESTED) {
            return cancellation;
        }
        var item = targetLoader.load(userId, orderId, itemId);
        item.updateStatus(OrderItem.OrderItemStatus.CANCELLED);
        cancellation.complete();
        return cancellation;
    }
}
