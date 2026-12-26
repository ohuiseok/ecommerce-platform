package com.ecommerce.monolith.order;

import com.ecommerce.monolith.order.entity.Order;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderRefundAmountTest {

    @Test
    void successfulRefundsAccumulateUpToOriginalPaymentWithoutChangingSnapshots() {
        Order order = Order.builder().totalAmount(new BigDecimal("25000.00"))
                .originalAmount(new BigDecimal("30000.00"))
                .discountAmount(new BigDecimal("5000.00")).build();

        order.accumulateSuccessfulRefund(new BigDecimal("16666.00"));
        assertThat(order.getRefundedAmount()).isEqualByComparingTo("16666.00");
        assertThat(order.getRemainingPaymentAmount()).isEqualByComparingTo("8334.00");
        order.accumulateSuccessfulRefund(new BigDecimal("8334.00"));
        order.accumulateSuccessfulRefund(BigDecimal.ZERO);

        assertThat(order.getRefundedAmount()).isEqualByComparingTo("25000.00");
        assertThat(order.getRemainingPaymentAmount()).isEqualByComparingTo("0");
        assertThat(order.getTotalAmount()).isEqualByComparingTo("25000.00");
        assertThat(order.getOriginalAmount()).isEqualByComparingTo("30000.00");
        assertThat(order.getDiscountAmount()).isEqualByComparingTo("5000.00");
        assertThat(order.getStatus()).isEqualTo(Order.OrderStatus.PENDING);
    }

    @Test
    void invalidAmountsAndRepeatedAmountsBeyondBalanceLeaveAccumulationUnchanged() {
        Order order = Order.builder().totalAmount(new BigDecimal("100.00")).build();
        order.accumulateSuccessfulRefund(new BigDecimal("60.00"));

        for (BigDecimal invalid : new BigDecimal[]{null, new BigDecimal("-1"),
                new BigDecimal("0.001"), new BigDecimal("40.01"), new BigDecimal("60.00")}) {
            assertThatThrownBy(() -> order.accumulateSuccessfulRefund(invalid))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(order.getRefundedAmount()).isEqualByComparingTo("60.00");
            assertThat(order.getRemainingPaymentAmount()).isEqualByComparingTo("40.00");
        }
        order.accumulateSuccessfulRefund(new BigDecimal("40.000"));
        assertThat(order.getRefundedAmount()).isEqualByComparingTo("100.00");
    }

    @Test
    void newOrdersStartWithNoRefunds() {
        Order order = Order.builder().totalAmount(new BigDecimal("25000.00")).build();

        assertThat(order.getRefundedAmount()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(new Order().getRefundedAmount()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(order.getRemainingPaymentAmount()).isEqualByComparingTo("25000.00");
        assertThat(order.getRefundableAmount(false)).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(order.getRefundableAmount(true)).isEqualByComparingTo("25000.00");
    }

    @Test
    void partialAndFullRefundsPreserveOriginalPaymentAmount() {
        Order order = Order.builder()
                .totalAmount(new BigDecimal("25000.00"))
                .refundedAmount(new BigDecimal("16666.00"))
                .status(Order.OrderStatus.CANCELLED)
                .build();

        assertThat(order.getRemainingPaymentAmount()).isEqualByComparingTo("8334.00");
        assertThat(order.getRefundableAmount(true)).isEqualByComparingTo("8334.00");
        assertThat(order.getRefundableAmount(false)).isEqualByComparingTo(BigDecimal.ZERO);

        order.setRefundedAmount(new BigDecimal("25000.00"));

        assertThat(order.getRemainingPaymentAmount()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(order.getRefundableAmount(true)).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(order.getTotalAmount()).isEqualByComparingTo("25000.00");
    }
}
