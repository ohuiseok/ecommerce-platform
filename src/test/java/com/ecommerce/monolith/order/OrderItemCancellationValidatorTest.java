package com.ecommerce.monolith.order;

import com.ecommerce.monolith.common.exception.BusinessException;
import com.ecommerce.monolith.common.exception.ErrorCode;
import com.ecommerce.monolith.order.entity.Order;
import com.ecommerce.monolith.order.entity.OrderItem;
import com.ecommerce.monolith.order.service.OrderItemCancellationValidator;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import static org.assertj.core.api.Assertions.*;

class OrderItemCancellationValidatorTest {
    private final OrderItemCancellationValidator validator = new OrderItemCancellationValidator();

    private Order order() {
        Order order = Order.builder().userId(1L).build();
        order.addOrderItem(OrderItem.builder().orderItemId(10L).quantity(3).build());
        return order;
    }

    @Test
    void ownerCanSelectEntireLineWithoutMutatingIt() {
        Order order = order();
        assertThat(validator.validate(order, 1L, 10L)).isSameAs(order.getOrderItems().get(0));
        assertThat(validator.validate(order, 1L, 10L).getQuantity()).isEqualTo(3);
        assertThat(order.getStatus()).isEqualTo(Order.OrderStatus.PENDING);
        assertThat(order.getOrderItems().get(0).getStatus()).isEqualTo(OrderItem.OrderItemStatus.ORDERED);
    }

    @Test
    void ownershipIsCheckedBeforeTargetExistence() {
        for (Long userId : new Long[]{null, 2L}) {
            for (Long lineId : new Long[]{10L, 99L, null}) {
                assertThatThrownBy(() -> validator.validate(order(), userId, lineId))
                        .isInstanceOf(AccessDeniedException.class);
            }
        }
    }

    @Test
    void lineOutsideOrderIsRejected() {
        for (Long lineId : new Long[]{99L, null}) {
            assertThatThrownBy(() -> validator.validate(order(), 1L, lineId))
                    .isInstanceOfSatisfying(BusinessException.class,
                            ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.ORDER_ITEM_NOT_FOUND));
        }
    }

    @Test
    void changedOrderOrLineStateIsRejectedIncludingCancellationRetry() {
        for (Order.OrderStatus status : Order.OrderStatus.values()) {
            if (status == Order.OrderStatus.PENDING) continue;
            Order order = order();
            order.setStatus(status);
            assertRejected(order);
        }
        for (OrderItem.OrderItemStatus status : OrderItem.OrderItemStatus.values()) {
            if (status == OrderItem.OrderItemStatus.ORDERED) continue;
            Order order = order();
            order.getOrderItems().clear();
            order.addOrderItem(OrderItem.builder().orderItemId(10L).status(status).build());
            assertRejected(order);
        }
    }

    private void assertRejected(Order order) {
        assertThatThrownBy(() -> validator.validate(order, 1L, 10L))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.ORDER_CANCELLATION_NOT_ALLOWED));
    }
}
