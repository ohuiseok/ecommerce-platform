package com.ecommerce.monolith.order.service;

import com.ecommerce.monolith.order.dto.OrderResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OrderItemCancellationService {
    private final OrderItemCancellationProcessingService processingService;

    /** 주문·쿠폰 복구 연동 전의 내부 진입점으로, 아직 사용자 API에는 노출하지 않는다. */
    @Transactional
    public OrderResponse.ItemCancellationInfo cancel(Long userId, Long orderId, Long itemId, String key) {
        return OrderResponse.ItemCancellationInfo.from(processingService.process(userId, orderId, itemId, key));
    }
}
