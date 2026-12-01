package com.ecommerce.monolith.order;

import com.ecommerce.monolith.order.dto.OrderRequest;
import com.ecommerce.monolith.order.entity.OrderItemCancellation;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OrderItemCancellationRequestTest {
    @Test
    void missingBlankAndOversizedKeysAreRejected() throws Exception {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            for (String key : new String[]{null, "", " \t\n", "k".repeat(101)}) {
                OrderRequest.CancelItem request = new OrderRequest.CancelItem();
                request.setIdempotencyKey(key);
                assertThat(factory.getValidator().validate(request)).isNotEmpty();
            }
            OrderRequest.CancelItem missingKey = new ObjectMapper()
                    .readValue("{}", OrderRequest.CancelItem.class);
            assertThat(factory.getValidator().validate(missingKey)).isNotEmpty();
        }
    }

    @Test
    void validKeysDeserializeAndMatchCancellationHistoryWithoutNormalization() throws Exception {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            ObjectMapper mapper = new ObjectMapper();
            for (String key : new String[]{"k", "k".repeat(100), " retry-key "}) {
                OrderRequest.CancelItem original = new OrderRequest.CancelItem();
                original.setIdempotencyKey(key);
                OrderRequest.CancelItem request = mapper.readValue(
                        mapper.writeValueAsString(original), OrderRequest.CancelItem.class);
                assertThat(factory.getValidator().validate(request)).isEmpty();
                assertThat(OrderItemCancellation.requested(1L, 2L, 3L, request.getIdempotencyKey())
                        .getIdempotencyKey()).isEqualTo(key);
            }
        }
    }
}
