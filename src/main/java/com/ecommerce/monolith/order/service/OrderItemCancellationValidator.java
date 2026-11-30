package com.ecommerce.monolith.order.service;

import com.ecommerce.monolith.common.exception.BusinessException;
import com.ecommerce.monolith.common.exception.ErrorCode;
import com.ecommerce.monolith.order.entity.Order;
import com.ecommerce.monolith.order.entity.OrderItem;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

@Component
public class OrderItemCancellationValidator {

    /** 실제 취소 트랜잭션에서 읽은 최신 주문에 적용한다. 라인의 수량 전체만 취소 대상이다. */
    public OrderItem validate(Order order, Long authenticatedUserId, Long orderItemId) {
        // 라인 존재 여부나 상태보다 소유권을 먼저 확인한다.
        if (authenticatedUserId == null || !authenticatedUserId.equals(order.getUserId())) {
            throw new AccessDeniedException("주문 소유자만 라인을 취소할 수 있습니다");
        }
        OrderItem item = order.getOrderItems().stream()
                .filter(line -> orderItemId != null && orderItemId.equals(line.getOrderItemId()))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.ORDER_ITEM_NOT_FOUND));
        if (order.getStatus() != Order.OrderStatus.PENDING
                || item.getStatus() != OrderItem.OrderItemStatus.ORDERED) {
            throw new BusinessException(ErrorCode.ORDER_CANCELLATION_NOT_ALLOWED,
                    "결제 대기 주문의 ORDERED 라인만 결제 전 취소할 수 있습니다");
        }
        return item;
    }
}
