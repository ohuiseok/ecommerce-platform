package com.ecommerce.monolith.order;

import com.ecommerce.monolith.common.exception.BusinessException;
import com.ecommerce.monolith.common.exception.ErrorCode;
import com.ecommerce.monolith.order.entity.OrderItemCancellation;
import com.ecommerce.monolith.order.repository.OrderItemCancellationRepository;
import com.ecommerce.monolith.order.service.OrderItemCancellationPreparationService;
import com.ecommerce.monolith.order.service.OrderItemCancellationTargetLoader;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class OrderItemCancellationPreparationServiceTest {
    private final OrderItemCancellationRepository repository = mock(OrderItemCancellationRepository.class);
    private final OrderItemCancellationTargetLoader loader = mock(OrderItemCancellationTargetLoader.class);
    private final OrderItemCancellationPreparationService service =
            new OrderItemCancellationPreparationService(repository, loader);

    @Test
    void newRequestIsValidatedAndSavedAfterKeyLock() {
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));
        var result = service.prepare(1L, 2L, 3L, "key");
        assertThat(result.getStatus()).isEqualTo(OrderItemCancellation.Status.REQUESTED);
        assertThat(result.matchesTarget(2L, 3L)).isTrue();
        var sequence = inOrder(repository, loader);
        sequence.verify(repository).lockIdempotencyKey("order-item-cancellation:1:key");
        sequence.verify(repository).findByUserIdAndIdempotencyKey(1L, "key");
        sequence.verify(loader).load(1L, 2L, 3L);
        sequence.verify(repository).save(result);
    }

    @Test
    void retriesReturnOriginalResultWithoutRevalidatingCancelledLine() {
        for (var status : OrderItemCancellation.Status.values()) {
            var existing = OrderItemCancellation.requested(1L, 2L, 3L, "key");
            if (status == OrderItemCancellation.Status.COMPLETED) existing.complete();
            if (status == OrderItemCancellation.Status.FAILED) existing.fail("처리 실패");
            when(repository.findByUserIdAndIdempotencyKey(1L, "key")).thenReturn(Optional.of(existing));
            assertThat(service.prepare(1L, 2L, 3L, "key")).isSameAs(existing);
            assertThat(existing.getStatus()).isEqualTo(status);
        }
        verifyNoInteractions(loader);
        verify(repository, never()).save(any());
    }

    @Test
    void keyCannotBeReusedForAnotherOrderOrLine() {
        when(repository.findByUserIdAndIdempotencyKey(1L, "key"))
                .thenReturn(Optional.of(OrderItemCancellation.requested(1L, 2L, 3L, "key")));
        assertConflict(9L, 3L);
        assertConflict(2L, 9L);
        verifyNoInteractions(loader);
        verify(repository, never()).save(any());
    }

    private void assertConflict(Long orderId, Long itemId) {
        assertThatThrownBy(() -> service.prepare(1L, orderId, itemId, "key"))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.ORDER_CANCELLATION_KEY_CONFLICT));
    }

    @Test
    void invalidTargetDoesNotLeaveRequestHistory() {
        doThrow(new BusinessException(ErrorCode.ORDER_NOT_FOUND)).when(loader).load(1L, 2L, 3L);
        assertThatThrownBy(() -> service.prepare(1L, 2L, 3L, "key")).isInstanceOf(BusinessException.class);
        verify(repository, never()).save(any());
    }
}
