package com.ecommerce.monolith.payment;

import com.ecommerce.monolith.payment.entity.Refund;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.assertj.core.api.Assertions.*;

class RefundTest {
    private Refund request() {
        return Refund.requested(1L, 2L, 3L, 4L, new BigDecimal("100"), "refund-key");
    }

    @Test
    void completionReplayPreservesFirstResult() {
        var refund = request();
        assertThat(refund.getStatus()).isEqualTo(Refund.Status.REQUESTED);
        assertThat(refund.matchesRequest(2L, 3L, 4L, new BigDecimal("100.00"))).isTrue();
        assertThat(refund.matchesRequest(2L, 3L, 5L, new BigDecimal("100"))).isFalse();
        assertThat(refund.matchesRequest(2L, 3L, 4L, BigDecimal.ONE)).isFalse();
        refund.complete("pg-first");
        var processedAt = refund.getProcessedAt();
        refund.complete("pg-second");
        assertThat(refund.getPgRefundId()).isEqualTo("pg-first");
        assertThat(refund.getProcessedAt()).isEqualTo(processedAt);
        assertThatThrownBy(() -> refund.fail("late failure")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void failureReplayPreservesFirstReason() {
        var refund = request();
        refund.fail("declined");
        var processedAt = refund.getProcessedAt();
        refund.fail("other");
        assertThat(refund.getFailureReason()).isEqualTo("declined");
        assertThat(refund.getProcessedAt()).isEqualTo(processedAt);
        assertThatThrownBy(() -> refund.complete("pg-id")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void invalidRequestsAreRejectedWithoutRoundingMoney() {
        for (String key : new String[]{null, "", "  ", "x".repeat(101)}) {
            assertThatThrownBy(() -> Refund.requested(1L, 2L, 3L, 4L, BigDecimal.ONE, key))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (BigDecimal amount : new BigDecimal[]{null, new BigDecimal("-1"),
                new BigDecimal("0.001"), new BigDecimal("100000000")}) {
            assertThatThrownBy(() -> Refund.requested(1L, 2L, 3L, 4L, amount, "key"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> Refund.requested(1L, null, 3L, 4L, BigDecimal.ONE, "key"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(Refund.requested(1L, 2L, 3L, 4L, BigDecimal.ZERO, "key").getAmount())
                .isEqualByComparingTo(BigDecimal.ZERO);
        assertThatThrownBy(() -> request().complete(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> request().fail(" ")).isInstanceOf(IllegalArgumentException.class);
    }
}
