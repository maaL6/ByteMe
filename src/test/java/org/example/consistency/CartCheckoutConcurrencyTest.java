package org.example.consistency;

import org.example.dto.AddToCartRequest;
import org.example.dto.CreateOrderRequest;
import org.example.entity.OrderType;
import org.example.entity.PaymentMethod;
import org.example.service.CartService;
import org.example.service.OrderService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * E4: khách thêm món trong lúc checkout không được mất món đó (không vào đơn và
 * cũng không còn trong giỏ).
 *
 * <p>Giỏ có 1 suất món; 1 luồng checkout, 1 luồng thêm thêm 1 suất cùng lúc.
 * Kỳ vọng: số lượng trong đơn + số lượng còn lại trong giỏ luôn bằng 2.
 */
class CartCheckoutConcurrencyTest extends AbstractIntegrationTest {
    private static final long FOOD_ID = 4L;
    private static final int ROUNDS = 40;

    @Autowired OrderService orders;
    @Autowired CartService carts;
    @Autowired JdbcTemplate db;

    @Test void itemAddedConcurrentlyWithCheckoutIsNeverLost() throws Exception {
        db.update("UPDATE foods SET stock_quantity = 100 WHERE id = ?", FOOD_ID);
        db.update("DELETE FROM order_items");
        db.update("DELETE FROM orders");
        db.update("DELETE FROM cart_items");
        db.update("DELETE FROM carts");

        CreateOrderRequest request = new CreateOrderRequest(OrderType.DINE_IN, "B05", null, null, null,
                PaymentMethod.CASH, "Ít cay");
        AddToCartRequest extra = new AddToCartRequest(FOOD_ID, 1);

        for (int round = 0; round < ROUNDS; round++) {
            long userId = 3000 + round;
            ensureBuyer(userId);
            carts.addToCart(userId, extra); // giỏ có 1 suất

            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch latch = new CountDownLatch(2);
            AtomicReference<Long> orderId = new AtomicReference<>(null);
            AtomicInteger checkoutErrors = new AtomicInteger();
            AtomicInteger addErrors = new AtomicInteger();
            pool.submit(() -> {
                try {
                    orderId.set(orders.create(userId, request).id());
                } catch (Exception ignored) {
                    checkoutErrors.incrementAndGet();
                } finally {
                    latch.countDown();
                }
            });
            pool.submit(() -> {
                try {
                    carts.addToCart(userId, extra);
                } catch (Exception ignored) {
                    addErrors.incrementAndGet();
                } finally {
                    latch.countDown();
                }
            });
            assertTrue(latch.await(30, TimeUnit.SECONDS));
            pool.shutdown();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));

            int total = inOrder(orderId.get(), FOOD_ID) + inCart(userId, FOOD_ID);
            assertEquals(2, total, "Vòng " + round
                    + ": món thêm vào lúc checkout chẳng được mất (đơn=" + inOrder(orderId.get(), FOOD_ID)
                    + ", giỏ=" + inCart(userId, FOOD_ID) + ")");
        }
    }
}
