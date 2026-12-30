package com.ecommerce.monolith.payment;

import com.ecommerce.monolith.order.entity.Order;
import com.ecommerce.monolith.order.entity.OrderItem;
import com.ecommerce.monolith.order.repository.OrderRepository;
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
    @Autowired com.ecommerce.monolith.payment.repository.RefundReconciliationTaskRepository reconciliationTasks;
    @Autowired OrderRepository orders;
    @Autowired RefundResultService results;
    @Autowired PlatformTransactionManager transactions;

    private Long prepare() {
        var order = orders.saveAndFlush(Order.builder()
                .userId(1L).totalAmount(new BigDecimal("100")).build());
        return prepare(order.getOrderId());
    }

    private Long prepare(Long orderId) {
        Long itemId = new TransactionTemplate(transactions).execute(status -> {
            var order = orders.findByIdForUpdate(orderId);
            var item = OrderItem.builder().productId(1L).productName("환불 상품")
                    .price(BigDecimal.TEN).quantity(1)
                    .status(OrderItem.OrderItemStatus.CONFIRMED).build();
            order.addOrderItem(item);
            orders.flush();
            return item.getOrderItemId();
        });
        return refunds.saveAndFlush(Refund.requested(1L, 2L, orderId, itemId,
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
        assertThat(orders.findById(replay.getOrderId()).orElseThrow().getRefundedAmount())
                .isEqualByComparingTo("10");
        assertThat(replay.getProcessedAt()).isEqualTo(first.getProcessedAt());
        assertLineStatus(replay, replay.getStatus() == Refund.Status.COMPLETED
                ? OrderItem.OrderItemStatus.CANCELLED : OrderItem.OrderItemStatus.CONFIRMED);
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
            assertThat(reconciliationTasks.findByRefundId(id).isPresent()).isEqualTo(!success);
            assertLineStatus(refund, success ? OrderItem.OrderItemStatus.CANCELLED
                    : OrderItem.OrderItemStatus.CONFIRMED);
            assertThat(orders.findById(refund.getOrderId()).orElseThrow().getRefundedAmount())
                    .isEqualByComparingTo(success ? "10" : "0");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void differentRefundsForSameOrderAccumulateUnderConcurrentResults() throws Exception {
        Long first = prepare();
        Long orderId = refunds.findById(first).orElseThrow().getOrderId();
        Long second = prepare(orderId);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var tasks = java.util.stream.Stream.of(first, second).map(id -> executor.submit(() -> {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
                return results.record(id, PgClient.PgResult.success("pg-" + id));
            })).toList();
            start.countDown();
            for (var task : tasks) assertThat(task.get(20, TimeUnit.SECONDS).status())
                    .isEqualTo(Refund.Status.COMPLETED);
            assertThat(orders.findById(orderId).orElseThrow().getRefundedAmount())
                    .isEqualByComparingTo("20");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void accumulationFailureRollsBackRefundResult() {
        Long id = prepare();
        Long orderId = refunds.findById(id).orElseThrow().getOrderId();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            orders.findByIdForUpdate(orderId).accumulateSuccessfulRefund(new BigDecimal("95"));
        });
        assertThatThrownBy(() -> results.record(id, PgClient.PgResult.success("over-limit")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(refunds.findById(id).orElseThrow().getStatus()).isEqualTo(Refund.Status.REQUESTED);
        assertThat(orders.findById(orderId).orElseThrow().getRefundedAmount()).isEqualByComparingTo("95");
        assertLineStatus(refunds.findById(id).orElseThrow(), OrderItem.OrderItemStatus.CONFIRMED);
    }

    @Test
    void failedReplayPreservesFirstReasonAndRejectsSuccess() {
        Long id = prepare();
        results.record(id, PgClient.PgResult.failure("first decline"));
        var first = refunds.findById(id).orElseThrow();
        results.record(id, PgClient.PgResult.failure("replayed decline"));
        var replay = refunds.findById(id).orElseThrow();
        assertThat(replay.getFailureReason()).isEqualTo("first decline");
        var task = reconciliationTasks.findByRefundId(id).orElseThrow();
        assertThat(task.getReason()).isEqualTo("first decline");
        assertThat(task.getCreatedAt()).isEqualTo(first.getProcessedAt());
        assertThat(task.getStatus()).isEqualTo(
                com.ecommerce.monolith.payment.entity.RefundReconciliationTask.Status.OPEN);
        assertThat(replay.getProcessedAt()).isEqualTo(first.getProcessedAt());
        assertLineStatus(replay, replay.getStatus() == Refund.Status.COMPLETED
                ? OrderItem.OrderItemStatus.CANCELLED : OrderItem.OrderItemStatus.CONFIRMED);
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
        assertThat(reconciliationTasks.findByRefundId(id)).isEmpty();
    }

    @Test
    void failedResultAndTaskCommitEvenWhenCallerRollsBack() {
        Long id = prepare();
        assertThatThrownBy(() -> new TransactionTemplate(transactions).execute(status -> {
            results.record(id, PgClient.PgResult.failure("declined"));
            throw new IllegalStateException("caller rollback");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(refunds.findById(id).orElseThrow().getStatus()).isEqualTo(Refund.Status.FAILED);
        assertThat(reconciliationTasks.findByRefundId(id)).isPresent();
    }
    private void assertLineStatus(Refund refund, OrderItem.OrderItemStatus expected) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            var order = orders.findById(refund.getOrderId()).orElseThrow();
            assertThat(order.getOrderItems().stream()
                    .filter(item -> item.getOrderItemId().equals(refund.getOrderItemId()))
                    .findFirst().orElseThrow().getStatus()).isEqualTo(expected);
        });
    }

}
