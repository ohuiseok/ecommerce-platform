package com.ecommerce.monolith.order;

import com.ecommerce.monolith.common.exception.BusinessException;
import com.ecommerce.monolith.common.exception.ErrorCode;
import com.ecommerce.monolith.order.entity.OrderItem;
import com.ecommerce.monolith.order.entity.OrderItemCancellation;
import com.ecommerce.monolith.order.service.OrderItemCancellationPreparationService;
import com.ecommerce.monolith.order.service.OrderItemCancellationProcessingService;
import com.ecommerce.monolith.order.service.OrderItemCancellationTargetLoader;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class OrderItemCancellationProcessingServiceTest {
    private final OrderItemCancellationPreparationService preparation = mock(OrderItemCancellationPreparationService.class);
    private final OrderItemCancellationTargetLoader loader = mock(OrderItemCancellationTargetLoader.class);
    private final OrderItemCancellationProcessingService service =
            new OrderItemCancellationProcessingService(preparation, loader);

    @Test
    void requestedLineIsCancelledAndReplayPreservesFirstResult() {
        var cancellation = OrderItemCancellation.requested(1L, 2L, 3L, "key");
        var item = OrderItem.builder().orderItemId(3L).quantity(2).build();
        when(preparation.prepare(1L, 2L, 3L, "key")).thenReturn(cancellation);
        when(loader.load(1L, 2L, 3L)).thenReturn(item);
        assertThat(service.process(1L, 2L, 3L, "key")).isSameAs(cancellation);
        var processedAt = cancellation.getProcessedAt();
        assertThat(item.getStatus()).isEqualTo(OrderItem.OrderItemStatus.CANCELLED);
        assertThat(cancellation.getStatus()).isEqualTo(OrderItemCancellation.Status.COMPLETED);
        assertThat(processedAt).isNotNull();
        assertThat(service.process(1L, 2L, 3L, "key")).isSameAs(cancellation);
        assertThat(cancellation.getProcessedAt()).isEqualTo(processedAt);
        verify(loader, times(1)).load(1L, 2L, 3L);
    }

    @Test
    void failedResultIsReturnedWithoutChangingLineOrHistory() {
        var cancellation = OrderItemCancellation.requested(1L, 2L, 3L, "key");
        cancellation.fail("기존 실패");
        when(preparation.prepare(1L, 2L, 3L, "key")).thenReturn(cancellation);
        assertThat(service.process(1L, 2L, 3L, "key")).isSameAs(cancellation);
        assertThat(cancellation.getStatus()).isEqualTo(OrderItemCancellation.Status.FAILED);
        assertThat(cancellation.getFailureReason()).isEqualTo("기존 실패");
        verifyNoInteractions(loader);
    }

    @Test
    void invalidTargetCannotBeMarkedCompleted() {
        var cancellation = OrderItemCancellation.requested(1L, 2L, 3L, "key");
        when(preparation.prepare(1L, 2L, 3L, "key")).thenReturn(cancellation);
        when(loader.load(1L, 2L, 3L)).thenThrow(new BusinessException(ErrorCode.ORDER_CANCELLATION_NOT_ALLOWED));
        assertThatThrownBy(() -> service.process(1L, 2L, 3L, "key")).isInstanceOf(BusinessException.class);
        assertThat(cancellation.getStatus()).isEqualTo(OrderItemCancellation.Status.REQUESTED);
        assertThat(cancellation.getProcessedAt()).isNull();
    }

    @Test
    void transactionIsRequiredBeforePreparingRequest() {
        var manager = new org.springframework.jdbc.datasource.DataSourceTransactionManager(mock(javax.sql.DataSource.class));
        var factory = new ProxyFactory(service);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        var proxy = (OrderItemCancellationProcessingService) factory.getProxy();
        assertThatThrownBy(() -> proxy.process(1L, 2L, 3L, "key"))
                .isInstanceOf(IllegalTransactionStateException.class);
        verifyNoInteractions(preparation, loader);
    }
}
