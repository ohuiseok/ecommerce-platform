package com.ecommerce.monolith.payment;

import com.ecommerce.monolith.payment.client.PgClient;
import com.ecommerce.monolith.payment.entity.Refund;
import com.ecommerce.monolith.payment.repository.RefundRepository;
import com.ecommerce.monolith.payment.service.RefundResultService;
import com.ecommerce.monolith.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

class RefundResultIntegrationTest extends AbstractIntegrationTest {
    @Autowired RefundRepository refunds;
    @Autowired RefundResultService results;
    @Autowired PlatformTransactionManager transactions;

    private Long prepare() {
        return refunds.saveAndFlush(Refund.requested(1L, 2L, 3L, 4L,
                BigDecimal.TEN, UUID.randomUUID().toString())).getRefundId();
    }

    @Test
    void resultCommitsEvenWhenCallerRollsBackAndReplayPreservesFirstResult() {
        Long id = prepare();
        assertThatThrownBy(() -> new TransactionTemplate(transactions).execute(status -> {
            results.record(id, PgClient.PgResult.success("pg-first"));
            throw new IllegalStateException("caller rollback");
        })).isInstanceOf(IllegalStateException.class);
        var first = refunds.findById(id).orElseThrow();
        results.record(id, PgClient.PgResult.success("pg-replay"));
        var replay = refunds.findById(id).orElseThrow();
        assertThat(replay.getStatus()).isEqualTo(Refund.Status.COMPLETED);
        assertThat(replay.getPgRefundId()).isEqualTo("pg-first");
        assertThat(replay.getProcessedAt()).isEqualTo(first.getProcessedAt());
        assertThatThrownBy(() -> results.record(id, PgClient.PgResult.failure("conflict")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(refunds.findById(id).orElseThrow().getStatus()).isEqualTo(Refund.Status.COMPLETED);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void concurrentResultsCommitOnce(boolean success) throws Exception {
        Long id = prepare();
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        Callable<Object> record = () -> {
            if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
            return results.record(id, success
                    ? PgClient.PgResult.success("pg-concurrent")
                    : PgClient.PgResult.failure("declined"));
        };
        try {
            var first = executor.submit(record);
            var second = executor.submit(record);
            start.countDown();
            assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(second.get(20, TimeUnit.SECONDS));
            var refund = refunds.findById(id).orElseThrow();
            assertThat(refund.getStatus()).isEqualTo(success ? Refund.Status.COMPLETED : Refund.Status.FAILED);
            assertThat(refund.getPgRefundId()).isEqualTo(success ? "pg-concurrent" : null);
            assertThat(refund.getFailureReason()).isEqualTo(success ? null : "declined");
            assertThat(refund.getVersion()).isEqualTo(1L);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void failedReplayPreservesFirstReasonAndRejectsSuccess() {
        Long id = prepare();
        results.record(id, PgClient.PgResult.failure("first decline"));
        var first = refunds.findById(id).orElseThrow();
        results.record(id, PgClient.PgResult.failure("replayed decline"));
        var replay = refunds.findById(id).orElseThrow();
        assertThat(replay.getFailureReason()).isEqualTo("first decline");
        assertThat(replay.getProcessedAt()).isEqualTo(first.getProcessedAt());
        assertThat(replay.getVersion()).isEqualTo(first.getVersion());
        assertThatThrownBy(() -> results.record(id, PgClient.PgResult.success("conflict")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(refunds.findById(id).orElseThrow().getStatus()).isEqualTo(Refund.Status.FAILED);
    }

    @Test
    void invalidResultLeavesRequestPending() {
        Long id = prepare();
        assertThatThrownBy(() -> results.record(id, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> results.record(Long.MAX_VALUE, PgClient.PgResult.success("missing")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> results.record(id, PgClient.PgResult.failure("")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> results.record(id, PgClient.PgResult.success("")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(refunds.findById(id).orElseThrow().getStatus()).isEqualTo(Refund.Status.REQUESTED);
    }
}
