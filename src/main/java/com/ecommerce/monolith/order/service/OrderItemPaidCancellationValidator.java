package com.ecommerce.monolith.order.service;

import com.ecommerce.monolith.common.exception.BusinessException;
import com.ecommerce.monolith.common.exception.ErrorCode;
import com.ecommerce.monolith.order.entity.Order;
import com.ecommerce.monolith.order.entity.OrderItem;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/** 환불 준비 트랜잭션에서 잠금 조회한 최신 주문에 적용한다. */
@Component
public class OrderItemPaidCancellationValidator {
    public record Target(OrderItem item, BigDecimal refundAmount) {}

    public Target validate(Order order, Long userId, Long itemId) {
        if (userId == null || !userId.equals(order.getUserId())) {
            throw new AccessDeniedException("주문 소유자만 라인을 취소할 수 있습니다");
        }
        OrderItem item = order.getOrderItems().stream()
                .filter(line -> itemId != null && itemId.equals(line.getOrderItemId()))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.ORDER_ITEM_NOT_FOUND));
        // 다른 라인이 배송 중이어도 대상 라인이 출고 전이면 취소 가능하다.
        if (order.getStatus() == null || order.getStatus() == Order.OrderStatus.PENDING
                || order.getStatus() == Order.OrderStatus.CANCELLED
                || (item.getStatus() != OrderItem.OrderItemStatus.CONFIRMED
                    && item.getStatus() != OrderItem.OrderItemStatus.PREPARING)) {
            throw new BusinessException(ErrorCode.ORDER_CANCELLATION_NOT_ALLOWED);
        }
        BigDecimal amount = item.getLinePaymentAmount();
        if (amount == null || amount.signum() < 0) {
            throw new BusinessException(ErrorCode.ORDER_CANCELLATION_NOT_ALLOWED,
                    "라인 결제 금액 스냅샷이 없어 환불액을 확정할 수 없습니다");
        }
        return new Target(item, amount);
    }
}
