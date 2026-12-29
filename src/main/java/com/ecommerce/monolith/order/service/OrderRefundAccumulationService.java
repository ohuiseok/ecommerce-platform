package com.ecommerce.monolith.order.service;

import com.ecommerce.monolith.order.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

/** 환불 이력의 최초 성공 검증과 같은 트랜잭션에서 호출한다. */
@Service
@RequiredArgsConstructor
public class OrderRefundAccumulationService {
    private final OrderRepository orders;

    @Transactional(propagation = Propagation.MANDATORY)
    public void accumulate(Long orderId, Long itemId, BigDecimal amount) {
        var order = orders.findByIdForUpdate(orderId);
        if (order == null) throw new IllegalArgumentException("주문 정보를 찾을 수 없습니다.");
        var item = order.getOrderItems().stream()
                .filter(line -> line.getOrderItemId().equals(itemId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("주문 라인을 찾을 수 없습니다."));
        item.updateStatus(com.ecommerce.monolith.order.entity.OrderItem.OrderItemStatus.CANCELLED);
        order.accumulateSuccessfulRefund(amount);
    }
}
