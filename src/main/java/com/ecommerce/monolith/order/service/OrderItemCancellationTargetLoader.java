package com.ecommerce.monolith.order.service;

import com.ecommerce.monolith.common.exception.BusinessException;
import com.ecommerce.monolith.common.exception.ErrorCode;
import com.ecommerce.monolith.order.entity.OrderItem;
import com.ecommerce.monolith.order.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OrderItemCancellationTargetLoader {
    private final OrderRepository orderRepository;
    private final OrderItemCancellationValidator validator;

    /** 호출자의 취소 트랜잭션이 끝날 때까지 주문 잠금을 유지한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public OrderItem load(Long authenticatedUserId, Long orderId, Long orderItemId) {
        var order = orderRepository.findByIdForUpdate(orderId);
        if (order == null) {
            throw new BusinessException(ErrorCode.ORDER_NOT_FOUND);
        }
        return validator.validate(order, authenticatedUserId, orderItemId);
    }
}
