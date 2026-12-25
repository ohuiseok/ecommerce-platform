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

class PaidOrderItemRefundIntegrationTest extends AbstractIntegrationTest {
    @Autowired OrderRepository orders;
    @Autowired PaymentRepository payments;
    @Autowired RefundRepository refunds;
    @Autowired com.ecommerce.monolith.payment.service.PaidOrderItemRefundService service;
    @org.springframework.boot.test.mock.mockito.MockBean com.ecommerce.monolith.payment.client.PgClient pg;
    @Autowired RefundPreparationService balances;

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void commitsPreparationBeforePgAndReplaysFinalResult(boolean success) {
        var order = order();
        var payment = payment(order, Payment.PaymentStatus.COMPLETED);
        Long item = order.getOrderItems().get(0).getOrderItemId();
        String key = UUID.randomUUID().toString();
        org.mockito.Mockito.when(pg.refund(org.mockito.ArgumentMatchers.eq("approved"),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString())).thenAnswer(call -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                    .isActualTransactionActive()).isFalse();
            var saved = refunds.findByUserIdAndIdempotencyKey(51L, key).orElseThrow();
            assertThat(saved.getStatus()).isEqualTo(com.ecommerce.monolith.payment.entity.Refund.Status.REQUESTED);
            assertThat(call.<String>getArgument(2)).isEqualTo("refund:" + saved.getRefundId());
            assertThat(call.<BigDecimal>getArgument(1)).isEqualByComparingTo("63.25");
            return success ? com.ecommerce.monolith.payment.client.PgClient.PgResult.success("pg-refund")
                    : com.ecommerce.monolith.payment.client.PgClient.PgResult.failure("declined");
        });
        var result = service.refund(51L, payment.getPaymentId(), order.getOrderId(), item, key);
        assertThat(result.status()).isEqualTo(success ? com.ecommerce.monolith.payment.entity.Refund.Status.COMPLETED
                : com.ecommerce.monolith.payment.entity.Refund.Status.FAILED);
        assertThat(service.refund(51L, payment.getPaymentId(), order.getOrderId(), item, key)).isEqualTo(result);
        org.mockito.Mockito.verify(pg).refund(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void unknownPgResultRetriesWithSameKeyAndReservedAmount() {
        var order = order();
        var payment = payment(order, Payment.PaymentStatus.COMPLETED);
        Long item = order.getOrderItems().get(0).getOrderItemId();
        String key = UUID.randomUUID().toString();
        org.mockito.Mockito.when(pg.refund(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString()))
                .thenThrow(new IllegalStateException("timeout"))
                .thenReturn(com.ecommerce.monolith.payment.client.PgClient.PgResult.success("recovered"));
        assertThatThrownBy(() -> service.refund(51L, payment.getPaymentId(), order.getOrderId(), item, key))
                .isInstanceOf(IllegalStateException.class);
        var pending = refunds.findByUserIdAndIdempotencyKey(51L, key).orElseThrow();
        assertThat(pending.getStatus()).isEqualTo(com.ecommerce.monolith.payment.entity.Refund.Status.REQUESTED);
        assertThat(balances.getBalance(payment.getPaymentId()).pendingAmount()).isEqualByComparingTo("63.25");
        var result = service.refund(51L, payment.getPaymentId(), order.getOrderId(), item, key);
        assertThat(result.refundId()).isEqualTo(pending.getRefundId());
        assertThat(result.status()).isEqualTo(com.ecommerce.monolith.payment.entity.Refund.Status.COMPLETED);
        org.mockito.Mockito.verify(pg, org.mockito.Mockito.times(2)).refund("approved", pending.getAmount(),
                "refund:" + pending.getRefundId());
    }

    @Test
    void zeroAmountCompletesWithoutPgCall() {
        var order = Order.builder().userId(51L).totalAmount(BigDecimal.TEN)
                .status(Order.OrderStatus.CONFIRMED).build();
        order.addOrderItem(OrderItem.builder().productId(1L).productName("무료 라인")
                .price(BigDecimal.TEN).quantity(1).linePaymentAmount(BigDecimal.ZERO)
                .status(OrderItem.OrderItemStatus.CONFIRMED).build());
        order = orders.saveAndFlush(order);
        var payment = payment(order, Payment.PaymentStatus.COMPLETED);
        var result = service.refund(51L, payment.getPaymentId(), order.getOrderId(),
                order.getOrderItems().get(0).getOrderItemId(), UUID.randomUUID().toString());
        assertThat(result.status()).isEqualTo(com.ecommerce.monolith.payment.entity.Refund.Status.COMPLETED);
        org.mockito.Mockito.verifyNoInteractions(pg);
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
                .amount(new BigDecimal("100")).method(Payment.PaymentMethod.CARD).status(status).pgTransactionId("approved").build());
    }
}
