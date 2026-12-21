package com.ecommerce.monolith.payment;

import com.ecommerce.monolith.common.exception.BusinessException;
import com.ecommerce.monolith.order.entity.Order;
import com.ecommerce.monolith.order.entity.OrderItem;
import com.ecommerce.monolith.order.repository.OrderRepository;
import com.ecommerce.monolith.payment.entity.Payment;
import com.ecommerce.monolith.payment.repository.PaymentRepository;
import com.ecommerce.monolith.payment.repository.RefundRepository;
import com.ecommerce.monolith.payment.service.PaidOrderItemRefundPreparationService;
import com.ecommerce.monolith.payment.service.RefundPreparationService;
import com.ecommerce.monolith.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class PaidOrderItemRefundPreparationIntegrationTest extends AbstractIntegrationTest {
    @Autowired OrderRepository orders;
    @Autowired PaymentRepository payments;
    @Autowired RefundRepository refunds;
    @Autowired PaidOrderItemRefundPreparationService service;
    @Autowired RefundPreparationService balances;

    @Test
    void lockedSnapshotPreparesRefundAndSameKeyReservesBalanceOnce() {
        var order = order();
        var item = order.getOrderItems().get(0);
        var payment = payment(order, Payment.PaymentStatus.COMPLETED);
        String key = UUID.randomUUID().toString();
        var prepared = service.prepare(51L, payment.getPaymentId(), order.getOrderId(), item.getOrderItemId(), key);
        assertThat(service.prepare(51L, payment.getPaymentId(), order.getOrderId(), item.getOrderItemId(), key))
                .isEqualTo(prepared);
        var refund = refunds.findById(prepared.refundId()).orElseThrow();
        assertThat(refund.getAmount()).isEqualByComparingTo("63.25");
        assertThat(refund.getOrderItemId()).isEqualTo(item.getOrderItemId());
        assertThat(balances.getBalance(payment.getPaymentId()).pendingAmount()).isEqualByComparingTo("63.25");
    }

    @Test
    void invalidOwnerLineOrPaymentDoesNotReserveRefund() {
        var order = order();
        Long itemId = order.getOrderItems().get(0).getOrderItemId();
        var unpaid = payment(order, Payment.PaymentStatus.FAILED);
        String key = UUID.randomUUID().toString();
        assertThatThrownBy(() -> service.prepare(99L, unpaid.getPaymentId(), order.getOrderId(), itemId, key))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.prepare(51L, unpaid.getPaymentId(), order.getOrderId(), -1L, key))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.prepare(51L, unpaid.getPaymentId(), order.getOrderId(), itemId, key))
                .isInstanceOf(IllegalArgumentException.class);
        var otherPayment = payment(order(), Payment.PaymentStatus.COMPLETED);
        assertThatThrownBy(() -> service.prepare(51L, otherPayment.getPaymentId(), order.getOrderId(), itemId, key))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(refunds.findByUserIdAndIdempotencyKey(51L, key)).isEmpty();
        assertThat(balances.getBalance(otherPayment.getPaymentId()).pendingAmount()).isEqualByComparingTo("0");
    }

    private Order order() {
        var order = Order.builder().userId(51L).totalAmount(new BigDecimal("100"))
                .status(Order.OrderStatus.CONFIRMED).build();
        order.addOrderItem(OrderItem.builder().productId(1L).productName("상품").price(new BigDecimal("100"))
                .quantity(1).linePaymentAmount(new BigDecimal("63.25"))
                .status(OrderItem.OrderItemStatus.CONFIRMED).build());
        return orders.saveAndFlush(order);
    }

    private Payment payment(Order order, Payment.PaymentStatus status) {
        return payments.saveAndFlush(Payment.builder().userId(51L).orderId(order.getOrderId())
                .amount(new BigDecimal("100")).method(Payment.PaymentMethod.CARD).status(status).build());
    }
}
