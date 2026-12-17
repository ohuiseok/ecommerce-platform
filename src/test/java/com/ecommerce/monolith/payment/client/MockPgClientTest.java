package com.ecommerce.monolith.payment.client;

import com.ecommerce.monolith.payment.entity.Payment;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MockPgClientTest {

    private final MockPgClient mockPgClient = new MockPgClient();

    private String approve() {
        return mockPgClient.charge(new BigDecimal("100"), Payment.PaymentMethod.CARD, "2").transactionId();
    }

    @Test
    void partialAndRemainingFullRefundReplayWithoutConsumingBalanceTwice() {
        String transaction = approve();
        PgClient.PgResult first = mockPgClient.refund(transaction, new BigDecimal("40"), "first");
        assertThat(first.success()).isTrue();
        assertThat(first.transactionId()).startsWith("MOCK-REFUND-");
        assertThat(mockPgClient.refund(transaction, new BigDecimal("40.00"), "first")).isEqualTo(first);
        assertThat(mockPgClient.refund(transaction, new BigDecimal("60"), "rest").success()).isTrue();
        assertThat(mockPgClient.refund(transaction, BigDecimal.ONE, "extra").success()).isFalse();
    }

    @Test
    void fullRefundAndFailureResultsAreIdempotentAndKeysCannotChangeTargets() {
        String transaction = approve();
        PgClient.PgResult failed = mockPgClient.refund(transaction, new BigDecimal("101"), "failed");
        assertThat(failed.success()).isFalse();
        assertThat(mockPgClient.refund(transaction, new BigDecimal("100"), "full").success()).isTrue();
        assertThat(mockPgClient.refund(transaction, new BigDecimal("101"), "failed")).isEqualTo(failed);
        assertThat(mockPgClient.refund(transaction, BigDecimal.ONE, "full").success()).isFalse();
        String other = approve();
        assertThat(mockPgClient.refund(other, new BigDecimal("100"), "full").success()).isFalse();
        assertThat(mockPgClient.refund(other, new BigDecimal("100"), "other").success()).isTrue();
    }

    @Test
    void invalidRefundRequestsDoNotConsumeBalance() {
        String transaction = approve();
        assertThat(mockPgClient.refund("unknown", BigDecimal.ONE, "unknown").success()).isFalse();
        assertThat(mockPgClient.refund(transaction, BigDecimal.ZERO, "zero").success()).isFalse();
        assertThat(mockPgClient.refund(transaction, BigDecimal.ONE.negate(), "negative").success()).isFalse();
        assertThat(mockPgClient.refund(transaction, null, "null").success()).isFalse();
        assertThat(mockPgClient.refund(transaction, BigDecimal.ONE, " ").success()).isFalse();
        assertThat(mockPgClient.refund(null, BigDecimal.ONE, "missing").success()).isFalse();
        assertThat(mockPgClient.refund(transaction, new BigDecimal("100"), "valid").success()).isTrue();
    }

    @Test
    void concurrentSameKeyReplaysAndDifferentKeysCannotExceedApproval() throws Exception {
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            String transaction = approve();
            var start = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.Callable<PgClient.PgResult> refund = () -> {
                start.await();
                return mockPgClient.refund(transaction, new BigDecimal("60"), "same");
            };
            var first = executor.submit(refund);
            var second = executor.submit(refund);
            start.countDown();
            assertThat(first.get().success()).isTrue();
            assertThat(second.get()).isEqualTo(first.get());
            var nextStart = new java.util.concurrent.CountDownLatch(1);
            var next = executor.submit(() -> {
                nextStart.await();
                return mockPgClient.refund(transaction, new BigDecimal("40"), "next");
            });
            var competing = executor.submit(() -> {
                nextStart.await();
                return mockPgClient.refund(transaction, new BigDecimal("40"), "competing");
            });
            nextStart.countDown();
            assertThat(java.util.stream.Stream.of(next.get(), competing.get())
                    .filter(PgClient.PgResult::success).count()).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void toEventCreatesApprovedEventFromSuccessfulChargeResult() {
        PgClient.PgResult chargeResult = PgClient.PgResult.success("MOCK-TX-1");

        MockPgClient.PgEvent event = mockPgClient.toEvent(1L, BigDecimal.valueOf(12000), chargeResult);

        assertThat(event.eventId()).startsWith("MOCK-EVENT-");
        assertThat(event.deliveryId()).startsWith("MOCK-DELIVERY-");
        assertThat(event.type()).isEqualTo(MockPgClient.PgEventType.PAYMENT_APPROVED);
        assertThat(event.orderId()).isEqualTo(1L);
        assertThat(event.transactionId()).isEqualTo("MOCK-TX-1");
        assertThat(event.amount()).isEqualByComparingTo("12000");
        assertThat(event.failureReason()).isNull();
        assertThat(event.occurredAt()).isNotNull();
    }

    @Test
    void toEventCreatesFailedEventFromFailedChargeResult() {
        PgClient.PgResult chargeResult = PgClient.PgResult.failure("카드 승인이 거절되었습니다");

        MockPgClient.PgEvent event = mockPgClient.toEvent(1L, BigDecimal.valueOf(12000), chargeResult);

        assertThat(event.type()).isEqualTo(MockPgClient.PgEventType.PAYMENT_FAILED);
        assertThat(event.orderId()).isEqualTo(1L);
        assertThat(event.transactionId()).isNull();
        assertThat(event.failureReason()).isEqualTo("카드 승인이 거절되었습니다");
    }

    @Test
    void cancelEventCreatesCancelledEvent() {
        MockPgClient.PgEvent event = mockPgClient.cancelEvent(1L, "MOCK-TX-1", BigDecimal.valueOf(12000));

        assertThat(event.type()).isEqualTo(MockPgClient.PgEventType.PAYMENT_CANCELLED);
        assertThat(event.orderId()).isEqualTo(1L);
        assertThat(event.transactionId()).isEqualTo("MOCK-TX-1");
        assertThat(event.amount()).isEqualByComparingTo("12000");
    }

    @Test
    void duplicateDeliveryKeepsEventIdentityButChangesDeliveryIdentity() {
        MockPgClient.PgEvent original = mockPgClient.toEvent(
                1L,
                BigDecimal.valueOf(12000),
                PgClient.PgResult.success("MOCK-TX-1")
        );

        MockPgClient.PgEvent duplicate = mockPgClient.duplicateDelivery(original);

        assertThat(duplicate.eventId()).isEqualTo(original.eventId());
        assertThat(duplicate.deliveryId()).isNotEqualTo(original.deliveryId());
        assertThat(duplicate.type()).isEqualTo(original.type());
        assertThat(duplicate.orderId()).isEqualTo(original.orderId());
        assertThat(duplicate.transactionId()).isEqualTo(original.transactionId());
        assertThat(duplicate.amount()).isEqualByComparingTo(original.amount());
        assertThat(duplicate.occurredAt()).isEqualTo(original.occurredAt());
    }

    @Test
    void approvedAndCancelledEventsRequireTransactionId() {
        assertThatThrownBy(() -> MockPgClient.PgEvent.approved(1L, " ", BigDecimal.valueOf(12000)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("transactionId");

        assertThatThrownBy(() -> MockPgClient.PgEvent.cancelled(1L, null, BigDecimal.valueOf(12000)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("transactionId");
    }

    @Test
    void failedEventRequiresFailureReason() {
        assertThatThrownBy(() -> MockPgClient.PgEvent.failed(1L, BigDecimal.valueOf(12000), " "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("failureReason");
    }

    @Test
    void chargeResultCanStillBeCreatedFromMockCardRule() {
        PgClient.PgResult success = mockPgClient.charge(
                BigDecimal.valueOf(12000),
                Payment.PaymentMethod.CARD,
                "4111111111111112"
        );
        PgClient.PgResult failure = mockPgClient.charge(
                BigDecimal.valueOf(12000),
                Payment.PaymentMethod.CARD,
                "4111111111111111"
        );

        assertThat(success.success()).isTrue();
        assertThat(success.transactionId()).startsWith("MOCK-");
        assertThat(failure.success()).isFalse();
        assertThat(failure.failureReason()).isEqualTo("카드 승인이 거절되었습니다");
    }
}
