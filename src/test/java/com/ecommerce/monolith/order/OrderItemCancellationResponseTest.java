package com.ecommerce.monolith.order;

import com.ecommerce.monolith.order.dto.OrderResponse;
import com.ecommerce.monolith.order.entity.OrderItemCancellation;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

class OrderItemCancellationResponseTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @ParameterizedTest
    @EnumSource(OrderItemCancellation.Status.class)
    void exposesStoredResultWithoutInternalIdempotencyFields(OrderItemCancellation.Status status) {
        var cancellation = OrderItemCancellation.requested(1L, 2L, 3L, "private-key");
        ReflectionTestUtils.setField(cancellation, "cancellationId", 4L);
        if (status == OrderItemCancellation.Status.COMPLETED) {
            cancellation.complete();
        } else if (status == OrderItemCancellation.Status.FAILED) {
            cancellation.fail("취소 처리 실패");
        }

        var response = OrderResponse.ItemCancellationInfo.from(cancellation);
        var json = mapper.valueToTree(response);

        assertThat(json.get("cancellationId").asLong()).isEqualTo(4L);
        assertThat(json.get("orderId").asLong()).isEqualTo(2L);
        assertThat(json.get("orderItemId").asLong()).isEqualTo(3L);
        assertThat(json.get("status").asText()).isEqualTo(status.name());
        assertThat(response.getRequestedAt()).isEqualTo(cancellation.getRequestedAt());
        assertThat(response.getProcessedAt()).isEqualTo(cancellation.getProcessedAt());
        assertThat(response.getFailureReason()).isEqualTo(cancellation.getFailureReason());
        assertThat(json.get("processedAt").isNull()).isEqualTo(status == OrderItemCancellation.Status.REQUESTED);
        assertThat(json.get("failureReason").isNull()).isEqualTo(status != OrderItemCancellation.Status.FAILED);
        assertThat(json.has("userId")).isFalse();
        assertThat(json.has("idempotencyKey")).isFalse();
        assertThat(json.has("version")).isFalse();
    }
}
