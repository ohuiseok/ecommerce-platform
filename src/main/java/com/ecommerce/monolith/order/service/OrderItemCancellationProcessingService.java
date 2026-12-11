package com.ecommerce.monolith.order.service;

import com.ecommerce.monolith.order.entity.Order;
import com.ecommerce.monolith.order.entity.OrderItem;
import com.ecommerce.monolith.order.entity.OrderItemCancellation;
import com.ecommerce.monolith.product.dto.ProductRequest;
import com.ecommerce.monolith.product.service.ProductService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OrderItemCancellationProcessingService {
    private final OrderItemCancellationPreparationService preparationService;
    private final OrderItemCancellationTargetLoader targetLoader;
    private final ProductService productService;
    private final com.ecommerce.monolith.coupon.service.CouponService couponService;

    /** 상위 취소 트랜잭션에서 라인·주문 상태와 재고·쿠폰을 함께 반영한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public OrderItemCancellation process(Long userId, Long orderId, Long itemId, String key) {
        var cancellation = preparationService.prepare(userId, orderId, itemId, key);
        if (cancellation.getStatus() != OrderItemCancellation.Status.REQUESTED) {
            return cancellation;
        }
        var item = targetLoader.load(userId, orderId, itemId);
        item.updateStatus(OrderItem.OrderItemStatus.CANCELLED);
        var order = item.getOrder();
        if (order.getOrderItems().stream()
                .allMatch(line -> line.getStatus() == OrderItem.OrderItemStatus.CANCELLED)) {
            order.updateStatus(Order.OrderStatus.CANCELLED);
            if (order.getUserCouponId() != null) {
                couponService.restoreCoupon(order.getUserCouponId());
            }
        }
        var stockUpdate = new ProductRequest.StockUpdate();
        stockUpdate.setQuantity(item.getQuantity());
        stockUpdate.setOperation(ProductRequest.Operation.INCREASE);
        // 재고 벌크 갱신이 영속성 컨텍스트를 비우므로 완료 상태를 먼저 flush 대상에 포함한다.
        // 재고 복구가 실패하면 상위 트랜잭션에서 라인과 이력 변경도 함께 롤백된다.
        cancellation.complete();
        productService.updateStock(item.getProductId(), stockUpdate);
        return cancellation;
    }
}
