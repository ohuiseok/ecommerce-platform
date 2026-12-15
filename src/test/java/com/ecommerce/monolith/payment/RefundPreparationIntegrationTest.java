package com.ecommerce.monolith.payment;

import com.ecommerce.monolith.payment.entity.Payment;
import com.ecommerce.monolith.payment.repository.PaymentRepository;
import com.ecommerce.monolith.payment.repository.RefundRepository;
import com.ecommerce.monolith.payment.service.RefundPreparationService;
import com.ecommerce.monolith.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

class RefundPreparationIntegrationTest extends AbstractIntegrationTest {
    @Autowired PaymentRepository payments;
    @Autowired RefundRepository refunds;
    @Autowired RefundPreparationService service;

    private Payment payment() {
        return payments.saveAndFlush(Payment.builder().userId(51L).orderId(52L)
                .amount(new BigDecimal("100.00")).method(Payment.PaymentMethod.CARD)
                .status(Payment.PaymentStatus.COMPLETED).build());
    }
    private RefundPreparationService.PreparedRefund prepare(Payment p, String key, String amount) {
        return service.prepare(51L, p.getPaymentId(), 52L, 53L, new BigDecimal(amount), key);
    }

    @Test
    void completedAndPendingAmountsConsumeBalanceButFailuresReleaseIt() {
        var p = payment();
        String key = UUID.randomUUID().toString();
        var first = prepare(p, key, "40");
        assertThat(prepare(p, key, "40.00")).isEqualTo(first);
        assertThatThrownBy(() -> prepare(p, key, "41")).isInstanceOf(IllegalArgumentException.class);
        var completed = refunds.findById(first.refundId()).orElseThrow();
        completed.complete("pg-success");
        refunds.saveAndFlush(completed);
        assertThat(prepare(p, key, "40").status()).isEqualTo(com.ecommerce.monolith.payment.entity.Refund.Status.COMPLETED);
        String failedKey = UUID.randomUUID().toString();
        var second = prepare(p, failedKey, "60");
        assertThat(service.getBalance(p.getPaymentId()).refundedAmount()).isEqualByComparingTo("40");
        assertThat(service.getBalance(p.getPaymentId()).availableAmount()).isEqualByComparingTo("0");
        assertThatThrownBy(() -> prepare(p, UUID.randomUUID().toString(), "0.01"))
                .isInstanceOf(IllegalArgumentException.class);
        var failed = refunds.findById(second.refundId()).orElseThrow();
        failed.fail("declined");
        refunds.saveAndFlush(failed);
        assertThat(prepare(p, failedKey, "60").status()).isEqualTo(com.ecommerce.monolith.payment.entity.Refund.Status.FAILED);
        assertThat(service.getBalance(p.getPaymentId()).availableAmount()).isEqualByComparingTo("60");
        prepare(p, UUID.randomUUID().toString(), "60");
    }

    @Test
    void concurrentRequestsCannotReserveMoreThanPaymentAndSameKeyReplays() throws Exception {
        for (boolean sameKey : new boolean[]{false, true}) {
            var p = payment();
            String key = UUID.randomUUID().toString();
            var start = new CountDownLatch(1);
            var executor = Executors.newFixedThreadPool(2);
            try {
                Callable<Long> first = () -> {
                    start.await(10, TimeUnit.SECONDS);
                    return prepare(p, key, "70").refundId();
                };
                Callable<Long> second = () -> {
                    start.await(10, TimeUnit.SECONDS);
                    try { return prepare(p, sameKey ? key : UUID.randomUUID().toString(), "70").refundId(); }
                    catch (IllegalArgumentException rejected) { return -1L; }
                };
                // Either distinct-key request may win.
                Callable<Long> safeFirst = () -> {
                    try { return first.call(); } catch (IllegalArgumentException rejected) { return -1L; }
                };
                var a = executor.submit(safeFirst);
                var b = executor.submit(second);
                start.countDown();
                Long x = a.get(20, TimeUnit.SECONDS), y = b.get(20, TimeUnit.SECONDS);
                if (sameKey) assertThat(x).isEqualTo(y).isPositive();
                else assertThat(java.util.List.of(x, y)).contains(-1L).anyMatch(id -> id > 0);
                assertThat(service.getBalance(p.getPaymentId()).pendingAmount()).isEqualByComparingTo("70");
            } finally { executor.shutdownNow(); }
        }
    }

    @Test
    void rejectsUnpaidOrUnownedPayment() {
        var p = payment();
        assertThatThrownBy(() -> service.prepare(99L, p.getPaymentId(), 52L, 53L,
                BigDecimal.ONE, UUID.randomUUID().toString())).isInstanceOf(IllegalArgumentException.class);
        p.fail("declined");
        payments.saveAndFlush(p);
        assertThatThrownBy(() -> prepare(p, UUID.randomUUID().toString(), "0"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(service.getBalance(p.getPaymentId()).availableAmount()).isEqualByComparingTo("0");
    }
}
