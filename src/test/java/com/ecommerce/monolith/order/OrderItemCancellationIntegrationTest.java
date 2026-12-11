package com.ecommerce.monolith.order;

import com.ecommerce.monolith.order.entity.OrderItemCancellation;
import com.ecommerce.monolith.order.repository.OrderItemCancellationRepository;
import com.ecommerce.monolith.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

class OrderItemCancellationIntegrationTest extends AbstractIntegrationTest {
    @Autowired
    private com.ecommerce.monolith.coupon.service.CouponService couponService;

    @Autowired
    private com.ecommerce.monolith.coupon.repository.CouponRepository couponRepository;

    @Autowired
    private com.ecommerce.monolith.coupon.repository.UserCouponRepository userCoupons;

    private com.ecommerce.monolith.coupon.entity.UserCoupon usedCoupon(Long orderId) {
        var now = java.time.LocalDateTime.now();
        var coupon = couponRepository.saveAndFlush(com.ecommerce.monolith.coupon.entity.Coupon.builder()
                .code(UUID.randomUUID().toString()).name("취소 복구 쿠폰")
                .discountType(com.ecommerce.monolith.coupon.entity.Coupon.DiscountType.FIXED_AMOUNT)
                .discountValue(java.math.BigDecimal.ONE).validFrom(now.minusDays(1))
                .validUntil(now.plusDays(1)).build());
        var issued = com.ecommerce.monolith.coupon.entity.UserCoupon.builder()
                .userId(1L).coupon(coupon).issuedAt(now).build();
        issued.use(orderId);
        return userCoupons.saveAndFlush(issued);
    }

    @Autowired
    private OrderItemCancellationRepository repository;

    @Test
    void concurrentSameUserKeyCreatesOneHistoryAndCanBeReplayed() throws Exception {
        String key = UUID.randomUUID().toString();
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        Callable<Boolean> insert = () -> {
            if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
            try {
                repository.saveAndFlush(OrderItemCancellation.requested(1L, 2L, 3L, key));
                return true;
            } catch (DataIntegrityViolationException duplicate) {
                return false;
            }
        };
        try {
            var first = executor.submit(insert);
            var second = executor.submit(insert);
            start.countDown();
            assertThat(java.util.List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
            var stored = repository.findByUserIdAndIdempotencyKey(1L, key).orElseThrow();
            assertThat(stored.matchesTarget(2L, 3L)).isTrue();
            assertThat(stored.matchesTarget(2L, 4L)).isFalse();
            stored.complete();
            repository.saveAndFlush(stored);
            var replay = repository.findByUserIdAndIdempotencyKey(1L, key).orElseThrow();
            assertThat(replay.getStatus()).isEqualTo(OrderItemCancellation.Status.COMPLETED);
            assertThat(replay.getRequestedAt()).isNotNull();
            assertThat(replay.getProcessedAt()).isNotNull();
            repository.saveAndFlush(OrderItemCancellation.requested(2L, 2L, 3L, key));
            assertThat(repository.findByUserIdAndIdempotencyKey(2L, key)).isPresent();
            assertThatThrownBy(() -> repository.saveAndFlush(
                    OrderItemCancellation.requested(1L, 2L, 4L, key)))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            executor.shutdownNow();
        }
    }

    @Autowired
    private org.springframework.transaction.support.TransactionTemplate transactionTemplate;

    @Test
    void concurrentPreparationReturnsSameHistoryWithoutUniqueViolation() throws Exception {
        var loader = org.mockito.Mockito.mock(
                com.ecommerce.monolith.order.service.OrderItemCancellationTargetLoader.class);
        var service = new com.ecommerce.monolith.order.service.OrderItemCancellationPreparationService(repository, loader);
        String key = UUID.randomUUID().toString();
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        Callable<Long> prepare = () -> {
            if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
            return transactionTemplate.execute(status -> service.prepare(1L, 2L, 3L, key).getCancellationId());
        };
        try {
            var first = executor.submit(prepare);
            var second = executor.submit(prepare);
            start.countDown();
            assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(second.get(20, TimeUnit.SECONDS));
            org.mockito.Mockito.verify(loader, org.mockito.Mockito.times(1)).load(1L, 2L, 3L);
        } finally {
            executor.shutdownNow();
        }
    }

    @Autowired
    private com.ecommerce.monolith.product.repository.ProductRepository products;

    @Autowired
    private com.ecommerce.monolith.product.service.ProductService productService;

    @Test
    void concurrentProcessingCompletesSameHistoryAndTransitionsLineOnce() throws Exception {
        var loader = org.mockito.Mockito.mock(
                com.ecommerce.monolith.order.service.OrderItemCancellationTargetLoader.class);
        var product = products.saveAndFlush(com.ecommerce.monolith.product.entity.Product.builder()
                .name("취소 재고 복구").price(java.math.BigDecimal.TEN).stockQuantity(0)
                .status(com.ecommerce.monolith.product.entity.Product.ProductStatus.OUT_OF_STOCK).build());
        var item = org.mockito.Mockito.spy(com.ecommerce.monolith.order.entity.OrderItem.builder()
                .productId(product.getProductId()).quantity(2).build());
        org.mockito.Mockito.when(loader.load(1L, 2L, 3L)).thenReturn(item);
        var parent = com.ecommerce.monolith.order.entity.Order.builder().build();
        parent.addOrderItem(item);
        var preparation = new com.ecommerce.monolith.order.service.OrderItemCancellationPreparationService(repository, loader);
        var processing = new com.ecommerce.monolith.order.service.OrderItemCancellationProcessingService(preparation, loader, productService, couponService);
        String key = UUID.randomUUID().toString();
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        Callable<Long> process = () -> {
            if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
            return transactionTemplate.execute(status -> processing.process(1L, 2L, 3L, key).getCancellationId());
        };
        try {
            var first = executor.submit(process);
            var second = executor.submit(process);
            start.countDown();
            assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(second.get(20, TimeUnit.SECONDS));
            org.mockito.Mockito.verify(item, org.mockito.Mockito.times(1)).updateStatus(
                    com.ecommerce.monolith.order.entity.OrderItem.OrderItemStatus.CANCELLED);
            transactionTemplate.executeWithoutResult(status -> processing.process(1L, 2L, 3L, key));
            var restored = products.findById(product.getProductId()).orElseThrow();
            assertThat(restored.getStockQuantity()).isEqualTo(2);
            assertThat(restored.getStatus()).isEqualTo(
                    com.ecommerce.monolith.product.entity.Product.ProductStatus.ACTIVE);
            var stored = repository.findByUserIdAndIdempotencyKey(1L, key).orElseThrow();
            assertThat(stored.getStatus()).isEqualTo(OrderItemCancellation.Status.COMPLETED);
            assertThat(stored.getProcessedAt()).isNotNull();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void enclosingTransactionRollbackRestoresStockAndRemovesHistory() {
        var product = products.saveAndFlush(com.ecommerce.monolith.product.entity.Product.builder()
                .name("취소 롤백").price(java.math.BigDecimal.TEN).stockQuantity(5).build());
        var loader = org.mockito.Mockito.mock(
                com.ecommerce.monolith.order.service.OrderItemCancellationTargetLoader.class);
        var item = com.ecommerce.monolith.order.entity.OrderItem.builder()
                .productId(product.getProductId()).quantity(2).build();
        org.mockito.Mockito.when(loader.load(1L, 2L, 3L)).thenReturn(item);
        var parent = com.ecommerce.monolith.order.entity.Order.builder().build();
        parent.addOrderItem(item);
        var preparation = new com.ecommerce.monolith.order.service.OrderItemCancellationPreparationService(repository, loader);
        var processing = new com.ecommerce.monolith.order.service.OrderItemCancellationProcessingService(
                preparation, loader, productService, couponService);
        String key = UUID.randomUUID().toString();
        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> {
            processing.process(1L, 2L, 3L, key);
            throw new IllegalStateException("상위 취소 처리 실패");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(products.findById(product.getProductId()).orElseThrow().getStockQuantity()).isEqualTo(5);
        assertThat(repository.findByUserIdAndIdempotencyKey(1L, key)).isEmpty();
    }

    @Autowired
    private com.ecommerce.monolith.order.service.OrderItemCancellationService cancellationService;

    @Autowired
    private com.ecommerce.monolith.order.repository.OrderRepository orders;

    @Test
    void entryServiceStartsTransactionAndReplaysCommittedResult() {
        var product = products.saveAndFlush(com.ecommerce.monolith.product.entity.Product.builder()
                .name("취소 진입점").price(java.math.BigDecimal.TEN).stockQuantity(0).build());
        var order = com.ecommerce.monolith.order.entity.Order.builder()
                .userId(1L).totalAmount(java.math.BigDecimal.TEN).build();
        order.addOrderItem(com.ecommerce.monolith.order.entity.OrderItem.builder()
                .productId(product.getProductId()).productName(product.getName())
                .price(java.math.BigDecimal.TEN).quantity(1).build());
        orders.saveAndFlush(order);
        Long itemId = order.getOrderItems().get(0).getOrderItemId();
        String key = UUID.randomUUID().toString();

        var first = cancellationService.cancel(1L, order.getOrderId(), itemId, key);
        var replay = cancellationService.cancel(1L, order.getOrderId(), itemId, key);
        assertThat(first.getStatus()).isEqualTo(OrderItemCancellation.Status.COMPLETED);
        assertThat(replay).usingRecursiveComparison().isEqualTo(first);
        assertThat(products.findById(product.getProductId()).orElseThrow().getStockQuantity()).isEqualTo(1);
        transactionTemplate.executeWithoutResult(status -> assertThat(
                orders.findById(order.getOrderId()).orElseThrow().getOrderItems().get(0).getStatus())
                .isEqualTo(com.ecommerce.monolith.order.entity.OrderItem.OrderItemStatus.CANCELLED));
    }

    @Test
    void entryServiceRollsBackLineAndHistoryWhenStockRestoreFails() {
        var order = com.ecommerce.monolith.order.entity.Order.builder()
                .userId(1L).totalAmount(java.math.BigDecimal.TEN).build();
        order.addOrderItem(com.ecommerce.monolith.order.entity.OrderItem.builder()
                .productId(Long.MAX_VALUE).productName("삭제된 상품")
                .price(java.math.BigDecimal.TEN).quantity(1).build());
        orders.saveAndFlush(order);
        var coupon = usedCoupon(order.getOrderId());
        order.setUserCouponId(coupon.getUserCouponId());
        orders.saveAndFlush(order);
        Long itemId = order.getOrderItems().get(0).getOrderItemId();
        String key = UUID.randomUUID().toString();

        assertThatThrownBy(() -> cancellationService.cancel(1L, order.getOrderId(), itemId, key))
                .isInstanceOf(com.ecommerce.monolith.common.exception.BusinessException.class);
        assertThat(userCoupons.findById(coupon.getUserCouponId()).orElseThrow().getStatus())
                .isEqualTo(com.ecommerce.monolith.coupon.entity.UserCoupon.CouponStatus.USED);
        assertThat(repository.findByUserIdAndIdempotencyKey(1L, key)).isEmpty();
        assertThat(orders.findById(order.getOrderId()).orElseThrow().getStatus())
                .isEqualTo(com.ecommerce.monolith.order.entity.Order.OrderStatus.PENDING);
        transactionTemplate.executeWithoutResult(status -> assertThat(
                orders.findById(order.getOrderId()).orElseThrow().getOrderItems().get(0).getStatus())
                .isEqualTo(com.ecommerce.monolith.order.entity.OrderItem.OrderItemStatus.ORDERED));
    }

    @Test
    void partialCancellationKeepsOrderPendingAndConcurrentFinalRequestsCancelOrder() throws Exception {
        var product = products.saveAndFlush(com.ecommerce.monolith.product.entity.Product.builder()
                .name("부분 취소 주문 집계").price(java.math.BigDecimal.TEN).stockQuantity(0).build());
        var order = com.ecommerce.monolith.order.entity.Order.builder()
                .userId(1L).totalAmount(java.math.BigDecimal.valueOf(20)).build();
        for (int i = 0; i < 2; i++) {
            order.addOrderItem(com.ecommerce.monolith.order.entity.OrderItem.builder()
                    .productId(product.getProductId()).productName(product.getName())
                    .price(java.math.BigDecimal.TEN).quantity(1).build());
        }
        orders.saveAndFlush(order);
        var coupon = usedCoupon(order.getOrderId());
        order.setUserCouponId(coupon.getUserCouponId());
        orders.saveAndFlush(order);
        Long firstId = order.getOrderItems().get(0).getOrderItemId();
        Long lastId = order.getOrderItems().get(1).getOrderItemId();
        cancellationService.cancel(1L, order.getOrderId(), firstId, UUID.randomUUID().toString());
        assertThat(orders.findById(order.getOrderId()).orElseThrow().getStatus())
                .isEqualTo(com.ecommerce.monolith.order.entity.Order.OrderStatus.PENDING);

        assertThat(userCoupons.findById(coupon.getUserCouponId()).orElseThrow().getStatus())
                .isEqualTo(com.ecommerce.monolith.coupon.entity.UserCoupon.CouponStatus.USED);
        String key = UUID.randomUUID().toString();
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        Callable<com.ecommerce.monolith.order.dto.OrderResponse.ItemCancellationInfo> cancel = () -> {
            if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
            return cancellationService.cancel(1L, order.getOrderId(), lastId, key);
        };
        try {
            var first = executor.submit(cancel);
            var second = executor.submit(cancel);
            start.countDown();
            assertThat(first.get(20, TimeUnit.SECONDS)).usingRecursiveComparison()
                    .isEqualTo(second.get(20, TimeUnit.SECONDS));
            assertThat(cancellationService.cancel(1L, order.getOrderId(), lastId, key).getStatus())
                    .isEqualTo(OrderItemCancellation.Status.COMPLETED);
            assertThat(orders.findById(order.getOrderId()).orElseThrow().getStatus())
                    .isEqualTo(com.ecommerce.monolith.order.entity.Order.OrderStatus.CANCELLED);
            var restoredCoupon = userCoupons.findById(coupon.getUserCouponId()).orElseThrow();
            assertThat(restoredCoupon.getStatus())
                    .isEqualTo(com.ecommerce.monolith.coupon.entity.UserCoupon.CouponStatus.ISSUED);
            assertThat(restoredCoupon.getUsedAt()).isNull();
            assertThat(restoredCoupon.getOrderId()).isNull();
            assertThat(products.findById(product.getProductId()).orElseThrow().getStockQuantity()).isEqualTo(2);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void staleResultCannotOverwriteCompletedHistory() {
        var saved = repository.saveAndFlush(OrderItemCancellation.requested(1L, 2L, 3L, UUID.randomUUID().toString()));
        var first = repository.findById(saved.getCancellationId()).orElseThrow();
        var stale = repository.findById(saved.getCancellationId()).orElseThrow();
        first.complete();
        repository.saveAndFlush(first);
        stale.fail("stale failure");
        assertThatThrownBy(() -> repository.saveAndFlush(stale))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(repository.findById(saved.getCancellationId()).orElseThrow().getStatus())
                .isEqualTo(OrderItemCancellation.Status.COMPLETED);
    }
}
