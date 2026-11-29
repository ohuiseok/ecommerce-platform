package com.ecommerce.monolith.order;

import com.ecommerce.monolith.order.entity.OrderItemCancellation;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class OrderItemCancellationTest {
    @Test
    void completionRetryPreservesOriginalResultAndRejectsFailure() {
        var request = OrderItemCancellation.requested(1L, 2L, 3L, "cancel-1");
        assertThat(request.getStatus()).isEqualTo(OrderItemCancellation.Status.REQUESTED);
        assertThat(request.matchesTarget(2L, 3L)).isTrue();
        assertThat(request.matchesTarget(2L, 4L)).isFalse();
        request.complete();
        var processedAt = request.getProcessedAt();
        request.complete();
        assertThat(request.getProcessedAt()).isEqualTo(processedAt);
        assertThatThrownBy(() -> request.fail("late failure")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void failureRetryPreservesReasonAndCannotBecomeSuccess() {
        var request = OrderItemCancellation.requested(1L, 2L, 3L, "cancel-2");
        request.fail("not cancellable");
        var processedAt = request.getProcessedAt();
        request.fail("different reason");
        assertThat(request.getFailureReason()).isEqualTo("not cancellable");
        assertThat(request.getProcessedAt()).isEqualTo(processedAt);
        assertThatThrownBy(request::complete).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void invalidIdentityOrKeyIsRejected() {
        for (String key : new String[]{null, "", "   ", "a".repeat(101)}) {
            assertThatThrownBy(() -> OrderItemCancellation.requested(1L, 2L, 3L, key))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> OrderItemCancellation.requested(null, 2L, 3L, "key"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OrderItemCancellation.requested(1L, 2L, 0L, "key"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
