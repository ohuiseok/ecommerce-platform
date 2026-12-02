package com.ecommerce.monolith.order;

import com.ecommerce.monolith.common.exception.BusinessException;
import com.ecommerce.monolith.common.exception.ErrorCode;
import com.ecommerce.monolith.order.entity.Order;
import com.ecommerce.monolith.order.entity.OrderItem;
import com.ecommerce.monolith.order.repository.OrderRepository;
import com.ecommerce.monolith.order.service.OrderItemCancellationTargetLoader;
import com.ecommerce.monolith.order.service.OrderItemCancellationValidator;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.aop.framework.ProxyFactory;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class OrderItemCancellationTargetLoaderTest {
    private final OrderRepository repository = mock(OrderRepository.class);
    private final OrderItemCancellationTargetLoader loader =
            new OrderItemCancellationTargetLoader(repository, new OrderItemCancellationValidator());

    @Test
    void lockedOrderIsValidatedAgainOnEachCall() {
        Order order = Order.builder().userId(1L).build();
        OrderItem item = OrderItem.builder().orderItemId(10L).quantity(3).build();
        order.addOrderItem(item);
        when(repository.findByIdForUpdate(2L)).thenReturn(order);
        assertThat(loader.load(1L, 2L, 10L)).isSameAs(item);
        assertThat(loader.load(1L, 2L, 10L)).isSameAs(item);
        assertThat(item.getStatus()).isEqualTo(OrderItem.OrderItemStatus.ORDERED);
        assertThatThrownBy(() -> loader.load(9L, 2L, 10L)).isInstanceOf(AccessDeniedException.class);
        item.updateStatus(OrderItem.OrderItemStatus.CANCELLED);
        assertThatThrownBy(() -> loader.load(1L, 2L, 10L))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.ORDER_CANCELLATION_NOT_ALLOWED));
        verify(repository, times(4)).findByIdForUpdate(2L);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void missingOrderUsesDomainError() {
        assertThatThrownBy(() -> loader.load(1L, 2L, 10L))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.ORDER_NOT_FOUND));
    }

    @Test
    void callWithoutTransactionIsRejectedBeforeReadingOrder() {
        var manager = new org.springframework.jdbc.datasource.DataSourceTransactionManager(mock(javax.sql.DataSource.class));
        var factory = new ProxyFactory(loader);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        var proxy = (OrderItemCancellationTargetLoader) factory.getProxy();
        assertThatThrownBy(() -> proxy.load(1L, 2L, 10L))
                .isInstanceOf(IllegalTransactionStateException.class);
        verifyNoInteractions(repository);
    }
}
