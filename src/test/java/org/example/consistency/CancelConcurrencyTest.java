package org.example.consistency;

import org.example.common.BusinessException;
import org.example.dto.CreateOrderRequest;
import org.example.entity.OrderStatus;
import org.example.entity.OrderType;
import org.example.entity.PaymentMethod;
import org.example.service.OrderService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * E2: hai yêu cầu hủy cùng một đơn đồng thời không được hoàn kho hai lần.
 */
class CancelConcurrencyTest extends AbstractIntegrationTest {
    @Autowired OrderService orders;
    @Autowired JdbcTemplate db;

    @Test void doubleCancelRestocksExactlyOnce() throws Exception {
        db.update("UPDATE foods SET stock_quantity = 10 WHERE id = 1"); // Phở bò tái
        db.update("DELETE FROM order_items");
        db.update("DELETE FROM orders");

        long orderId = orders.create(4, new CreateOrderRequest(OrderType.DINE_IN, "B05", null, null, null,
                PaymentMethod.CASH, "Ít cay")).id();
        assertEquals(OrderStatus.PENDING, orders.get(4, org.example.shared.api.Role.CUSTOMER, orderId).status());
        int stockBefore = stock(1); // đã bị trừ khi tạo đơn

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch latch = new CountDownLatch(2);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        AtomicInteger otherErrors = new AtomicInteger();
        for (int i = 0; i < 2; i++) {
            pool.submit(() -> {
                try {
                    orders.cancel(4, orderId);
                    successes.incrementAndGet();
                } catch (Exception error) {
                    if (error instanceof BusinessException be
                            && (be.code().equals("INVALID_ORDER_TRANSITION")
                            || be.code().equals("CONCURRENT_UPDATE"))) conflicts.incrementAndGet();
                    else otherErrors.incrementAndGet();
                } finally {
                    latch.countDown();
                }
            });
        }
        assertTrue(latch.await(30, TimeUnit.SECONDS));
        pool.shutdown();
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));

        assertEquals(1, successes.get(), "ĐÚNG MỘT yêu cầu hủy thành công");
        assertEquals(1, conflicts.get(), "Yêu cầu kia nhận 409, không hoàn kho nữa");
        assertEquals(0, otherErrors.get(), "Không được có lỗi 500");
        assertEquals(OrderStatus.CANCELLED, orders.get(4, org.example.shared.api.Role.CUSTOMER, orderId).status());
        // Tồn kho phải trở lại con số ngay trước khi tạo đơn (hoàn đúng 1 lần 2 suất món 1).
        assertEquals(stockBefore + 2, stock(1), "Hoàn tồn kho đúng một lần");
    }
}
