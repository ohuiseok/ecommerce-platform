package com.ecommerce.monolith.order.service;

import com.ecommerce.monolith.order.dto.OrderResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OrderItemCancellationService {
    private final OrderItemCancellationProcessingService processingService;

    /** 사용자 라인 취소를 재고·주문·쿠폰 복구와 같은 트랜잭션에서 처리한다. */
    @Transactional
    public OrderResponse.ItemCancellationInfo cancel(Long userId, Long orderId, Long itemId, String key) {
        return OrderResponse.ItemCancellationInfo.from(processingService.process(userId, orderId, itemId, key));
    }
}
