package com.ecommerce.monolith.order;

import com.ecommerce.monolith.common.exception.BusinessException;
import com.ecommerce.monolith.common.exception.ErrorCode;
import com.ecommerce.monolith.order.entity.Order;
import com.ecommerce.monolith.order.entity.OrderItem;
import com.ecommerce.monolith.order.service.OrderItemPaidCancellationValidator;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.*;

class OrderItemPaidCancellationValidatorTest {
    private final OrderItemPaidCancellationValidator validator = new OrderItemPaidCancellationValidator();

    private Order order(OrderItem.OrderItemStatus status, BigDecimal amount) {
        Order order = Order.builder().orderId(1L).userId(2L).status(Order.OrderStatus.CONFIRMED).build();
        order.addOrderItem(OrderItem.builder().orderItemId(3L).status(status)
                .price(new BigDecimal("99999")).quantity(2).linePaymentAmount(amount).build());
        return order;
    }

    @Test
    void returnsFixedDiscountedAmountAndAllowsRepeatValidationWithoutMutation() {
        for (var status : new OrderItem.OrderItemStatus[]{OrderItem.OrderItemStatus.CONFIRMED,
                OrderItem.OrderItemStatus.PREPARING}) {
            for (var amount : new BigDecimal[]{new BigDecimal("8334.00"), BigDecimal.ZERO}) {
                Order order = order(status, amount);
                order.setStatus(Order.OrderStatus.SHIPPED);
                var target = validator.validate(order, 2L, 3L);
                assertThat(target.refundAmount()).isEqualByComparingTo(amount);
                assertThat(validator.validate(order, 2L, 3L)).isEqualTo(target);
                assertThat(target.item().getStatus()).isEqualTo(status);
            }
        }
    }

    @Test
    void checksOwnerBeforeLineExistenceAndRejectsForeignLine() {
        Order order = order(OrderItem.OrderItemStatus.CONFIRMED, BigDecimal.TEN);
        for (Long user : new Long[]{null, 9L}) {
            assertThatThrownBy(() -> validator.validate(order, user, 99L))
                    .isInstanceOf(AccessDeniedException.class);
        }
        for (Long item : new Long[]{null, 99L}) {
            assertThatThrownBy(() -> validator.validate(order, 2L, item))
                    .isInstanceOfSatisfying(BusinessException.class,
                            ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.ORDER_ITEM_NOT_FOUND));
        }
    }

    @Test
    void rejectsIneligibleOrAlreadyProcessedLineOnNewRequest() {
        for (var status : OrderItem.OrderItemStatus.values()) {
            if (status == OrderItem.OrderItemStatus.CONFIRMED || status == OrderItem.OrderItemStatus.PREPARING) continue;
            assertRejected(order(status, BigDecimal.TEN));
        }
        for (var status : new Order.OrderStatus[]{Order.OrderStatus.PENDING, Order.OrderStatus.CANCELLED}) {
            Order order = order(OrderItem.OrderItemStatus.CONFIRMED, BigDecimal.TEN);
            order.setStatus(status);
            assertRejected(order);
        }
        assertRejected(order(OrderItem.OrderItemStatus.CONFIRMED, null));
        assertRejected(order(OrderItem.OrderItemStatus.CONFIRMED, BigDecimal.ONE.negate()));
    }

    private void assertRejected(Order order) {
        assertThatThrownBy(() -> validator.validate(order, 2L, 3L))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.ORDER_CANCELLATION_NOT_ALLOWED));
    }
}
