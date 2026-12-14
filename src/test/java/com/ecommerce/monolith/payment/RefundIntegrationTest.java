package com.ecommerce.monolith.payment;

import com.ecommerce.monolith.payment.entity.Refund;
import com.ecommerce.monolith.payment.repository.RefundRepository;
import com.ecommerce.monolith.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

class RefundIntegrationTest extends AbstractIntegrationTest {
    @Autowired private RefundRepository repository;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private Refund request(Long userId, String key) {
        return Refund.requested(userId, 2L, 3L, 4L, new BigDecimal("100.25"), key);
    }

    @Test
    void concurrentSameUserKeyStoresOneRequestAndReplaysPersistedResult() throws Exception {
        String key = UUID.randomUUID().toString();
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        Callable<Boolean> insert = () -> {
            if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
            try {
                repository.saveAndFlush(request(1L, key));
                return true;
            } catch (DataIntegrityViolationException duplicate) {
                return false;
            }
        };
        try {
            var first = executor.submit(insert);
            var second = executor.submit(insert);
            start.countDown();
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
            var refund = repository.findByUserIdAndIdempotencyKey(1L, key).orElseThrow();
            assertThat(refund.matchesRequest(2L, 3L, 4L, new BigDecimal("100.25"))).isTrue();
            refund.complete("pg-refund-id");
            repository.saveAndFlush(refund);
            var replay = repository.findByUserIdAndIdempotencyKey(1L, key).orElseThrow();
            assertThat(replay.getStatus()).isEqualTo(Refund.Status.COMPLETED);
            assertThat(replay.getPgRefundId()).isEqualTo("pg-refund-id");
            assertThat(replay.getRequestedAt()).isEqualTo(refund.getRequestedAt());
            assertThat(replay.getProcessedAt()).isEqualTo(refund.getProcessedAt());
            replay.complete("duplicate-result");
            repository.saveAndFlush(replay);
            assertThat(repository.findById(refund.getRefundId()).orElseThrow().getPgRefundId())
                    .isEqualTo("pg-refund-id");
            repository.saveAndFlush(request(2L, key));
            assertThat(repository.findByUserIdAndIdempotencyKey(2L, key)).isPresent();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void staleFailureCannotOverwriteCompletedRefund() {
        var saved = repository.saveAndFlush(request(1L, UUID.randomUUID().toString()));
        var success = repository.findById(saved.getRefundId()).orElseThrow();
        var failure = repository.findById(saved.getRefundId()).orElseThrow();
        success.complete("pg-id");
        repository.saveAndFlush(success);
        failure.fail("stale failure");
        assertThatThrownBy(() -> repository.saveAndFlush(failure))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(repository.findById(saved.getRefundId()).orElseThrow().getStatus())
                .isEqualTo(Refund.Status.COMPLETED);
    }

    @Test
    void databaseRejectsInvalidAmountAndStatus() {
        var saved = repository.saveAndFlush(request(1L, UUID.randomUUID().toString()));
        assertThatThrownBy(() -> jdbc.update("UPDATE refunds SET amount = -1 WHERE refund_id = ?",
                saved.getRefundId())).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE refunds SET status = 'UNKNOWN' WHERE refund_id = ?",
                saved.getRefundId())).isInstanceOf(DataIntegrityViolationException.class);
    }
}
