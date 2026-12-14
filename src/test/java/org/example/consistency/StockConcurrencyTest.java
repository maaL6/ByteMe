package org.example.consistency;

import org.example.common.BusinessException;
import org.example.dto.AddToCartRequest;
import org.example.dto.CreateOrderRequest;
import org.example.entity.OrderType;
import org.example.entity.PaymentMethod;
import org.example.service.CartService;
import org.example.service.OrderService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * E1: lost update tồn kho + E5: deadlock khi nhiều checkout cùng một món.
 *
 * <p>60 khách cùng mua 1 món còn đúng 50 suất. Kỳ vọng: đúng 50 đơn thành công,
 * 10 đơn bị từ chối {@code INSUFFICIENT_STOCK}, tồn kho về 0, không có lỗi 500
 * (bao gồm cả deadlock/timeout khóa).
 */
class StockConcurrencyTest extends AbstractIntegrationTest {
    private static final long FOOD_ID = 4L; // Bánh mì bò (seed: 50 suất)
    private static final int BUYERS = 60;
    private static final int SLOTS = 50;

    @Autowired OrderService orders;
    @Autowired CartService carts;
    @Autowired JdbcTemplate db;

    @Test void checkoutContentionSellsExactlyStockAndNoDeadlock() throws Exception {
        db.update("UPDATE foods SET stock_quantity = ? WHERE id = ?", SLOTS, FOOD_ID);
        db.update("DELETE FROM order_items");
        db.update("DELETE FROM orders");

        int baseUserId = 1000;
        for (int i = 0; i < BUYERS; i++) {
            long userId = baseUserId + i;
            ensureBuyer(userId);
            carts.addToCart(userId, new AddToCartRequest(FOOD_ID, 1));
        }
        CreateOrderRequest request = new CreateOrderRequest(OrderType.DINE_IN, "B05", null, null, null,
                PaymentMethod.CASH, "Ít cay");

        ExecutorService pool = Executors.newFixedThreadPool(BUYERS);
        CountDownLatch latch = new CountDownLatch(BUYERS);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger insufficient = new AtomicInteger();
        AtomicInteger otherErrors = new AtomicInteger();
        for (int i = 0; i < BUYERS; i++) {
            long userId = baseUserId + i;
            pool.submit(() -> {
                try {
                    orders.create(userId, request);
                    successes.incrementAndGet();
                } catch (Exception error) {
                    if (error instanceof BusinessException be
                            && "INSUFFICIENT_STOCK".equals(be.code())) insufficient.incrementAndGet();
                    else otherErrors.incrementAndGet();
                } finally {
                    latch.countDown();
                }
            });
        }
        assertTrue(latch.await(60, TimeUnit.SECONDS), "Không hết lượt trong thời gian chờ");
        pool.shutdown();
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));

        assertEquals(SLOTS, successes.get(), "Đúng số suất tồn kho được đặt thành công");
        assertEquals(BUYERS - SLOTS, insufficient.get(), "Phần còn lại bị từ chối hết hàng");
        assertEquals(0, otherErrors.get(), "Không được có lỗi 500 hay deadlock");
        assertEquals(0, stock(FOOD_ID), "Tồn kho về đúng 0");
        assertEquals(SLOTS, sold(FOOD_ID), "Tổng số đã bán bằng tồn kho ban đầu");
    }
}
