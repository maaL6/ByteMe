package org.example;

import org.example.common.BusinessException;
import org.example.dto.AddToCartRequest;
import org.example.dto.CreateOrderRequest;
import org.example.entity.OrderType;
import org.example.entity.PaymentMethod;
import org.example.service.CartService;
import org.example.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class ConcurrencyBaselineTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("concurrency_baseline")
            .withInitScript("db/schema.sql");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", MYSQL::getUsername);
        properties.add("spring.datasource.password", MYSQL::getPassword);
        TestAuthKeys.register(properties);
    }

    @Autowired private OrderService orderService;
    @Autowired private CartService cartService;
    @Autowired private JdbcTemplate db;

    @BeforeEach
    void seed() {
        // Clean up database tables and reload seed data before each test execution
        for (String table : List.of("order_items", "orders", "cart_items", "carts", "foods", "categories", "users")) {
            db.update("DELETE FROM " + table);
        }
        new ResourceDatabasePopulator(new ClassPathResource("db/seed.sql"))
                .execute(Objects.requireNonNull(db.getDataSource()));
    }

    @Test
    @DisplayName("Baseline 1: Concurrent checkout requests for limited food inventory")
    void testConcurrentCheckout_Baseline() throws InterruptedException {
        long foodId = 1L;
        int initialStockK = 8;
        List<Long> customerUserIds = new ArrayList<>();
        for (long userId = 100L; userId < 132L; userId++) {
            db.update("""
                    INSERT INTO users (id, full_name, email, phone, password_hash, role, status)
                    VALUES (?, ?, ?, ?, ?, 'CUSTOMER', 'ACTIVE')
                    """, userId, "Concurrency Customer " + userId, "concurrency-" + userId + "@example.test",
                    "09" + String.format("%08d", userId),
                    "$2b$10$G62Lilvg88zuj9uaBhyVS.6353AW89LP/D3PEnYridbRObApk.MfW");
            customerUserIds.add(userId);
        }
        int threadsN = customerUserIds.size();

        // 1. Set initial food stock to K = 8
        db.update("UPDATE foods SET stock_quantity = ? WHERE id = ?", initialStockK, foodId);

        // 2. Add 1 item to cart for each test customer user
        for (Long userId : customerUserIds) {
            cartService.addToCart(userId, new AddToCartRequest(foodId, 1));
        }

        // 3. Initialize thread pool and concurrency latches
        ExecutorService executor = Executors.newFixedThreadPool(threadsN);
        CountDownLatch readyLatch = new CountDownLatch(threadsN);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch finishLatch = new CountDownLatch(threadsN);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger outOfStockCount = new AtomicInteger(0);
        AtomicInteger unexpectedFailureCount = new AtomicInteger(0);

        for (Long userId : customerUserIds) {
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await(); // Synchronized execution start
                    orderService.create(userId, new CreateOrderRequest(
                            OrderType.DINE_IN, "B05", null, null, null, PaymentMethod.CASH, "Baseline checkout test"
                    ));
                    successCount.incrementAndGet();
                } catch (BusinessException e) {
                    if ("INSUFFICIENT_STOCK".equals(e.code())) {
                        outOfStockCount.incrementAndGet();
                    } else {
                        unexpectedFailureCount.incrementAndGet();
                    }
                } catch (Exception e) {
                    unexpectedFailureCount.incrementAndGet();
                } finally {
                    finishLatch.countDown();
                }
            });
        }

        readyLatch.await();
        startLatch.countDown(); // Trigger concurrent checkout execution
        finishLatch.await();
        executor.shutdown();

        int finalStock = db.queryForObject("SELECT stock_quantity FROM foods WHERE id = ?", Integer.class, foodId);
        int totalOrdersCreated = db.queryForObject(
                "SELECT COUNT(*) FROM orders WHERE user_id BETWEEN 100 AND 131", Integer.class);
        int totalUnitsStored = db.queryForObject("""
                SELECT COALESCE(SUM(oi.quantity), 0)
                FROM order_items oi JOIN orders o ON o.id = oi.order_id
                WHERE o.user_id BETWEEN 100 AND 131 AND oi.food_id = ?
                """, Integer.class, foodId);

        System.out.println("\n==========================================");
        System.out.println("=== BASELINE CHECKOUT RESULT (PHASE 1) ===");
        System.out.println("Initial Stock (K): " + initialStockK);
        System.out.println("Concurrent Checkout Threads (N): " + threadsN);
        System.out.println("Successful Checkouts (Returned DTO): " + successCount.get());
        System.out.println("Rejected for Insufficient Stock: " + outOfStockCount.get());
        System.out.println("Unexpected Failures: " + unexpectedFailureCount.get());
        System.out.println("Total Orders Created in DB: " + totalOrdersCreated);
        System.out.println("Total Units Stored in DB: " + totalUnitsStored);
        System.out.println("Remaining Stock in DB: " + finalStock);
        System.out.println("==========================================\n");

        assertEquals(8, successCount.get());
        assertEquals(24, outOfStockCount.get());
        assertEquals(0, unexpectedFailureCount.get());
        assertEquals(8, totalOrdersCreated);
        assertEquals(8, totalUnitsStored);
        assertEquals(0, finalStock);
    }

    @Test
    @DisplayName("A customer's parallel checkout requests create only one order")
    void testConcurrentCheckoutForSameCart() throws InterruptedException {
        long userId = 4L;
        long foodId = 1L;
        int initialStock = 8;
        db.update("DELETE FROM cart_items WHERE cart_id = (SELECT id FROM carts WHERE user_id = ?)", userId);
        db.update("UPDATE foods SET stock_quantity = ? WHERE id = ?", initialStock, foodId);
        cartService.addToCart(userId, new AddToCartRequest(foodId, 2));
        int ordersBefore = db.queryForObject("SELECT COUNT(*) FROM orders WHERE user_id = ?", Integer.class, userId);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch finishLatch = new CountDownLatch(2);
        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger emptyCartCount = new AtomicInteger();
        AtomicInteger unexpectedFailureCount = new AtomicInteger();

        for (int i = 0; i < 2; i++) {
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    orderService.create(userId, new CreateOrderRequest(
                            OrderType.DINE_IN, "B05", null, null, null, PaymentMethod.CASH, "Parallel checkout test"
                    ));
                    successCount.incrementAndGet();
                } catch (BusinessException e) {
                    if ("EMPTY_CART".equals(e.code())) {
                        emptyCartCount.incrementAndGet();
                    } else {
                        unexpectedFailureCount.incrementAndGet();
                    }
                } catch (Exception e) {
                    unexpectedFailureCount.incrementAndGet();
                } finally {
                    finishLatch.countDown();
                }
            });
        }

        readyLatch.await();
        startLatch.countDown();
        finishLatch.await();
        executor.shutdown();

        int ordersAfter = db.queryForObject("SELECT COUNT(*) FROM orders WHERE user_id = ?", Integer.class, userId);
        int finalStock = db.queryForObject("SELECT stock_quantity FROM foods WHERE id = ?", Integer.class, foodId);
        int remainingCartItems = db.queryForObject("""
                SELECT COUNT(*) FROM cart_items ci
                JOIN carts c ON c.id = ci.cart_id
                WHERE c.user_id = ?
                """, Integer.class, userId);

        assertEquals(1, successCount.get());
        assertEquals(1, emptyCartCount.get());
        assertEquals(0, unexpectedFailureCount.get());
        assertEquals(ordersBefore + 1, ordersAfter);
        assertEquals(initialStock - 2, finalStock);
        assertEquals(0, remainingCartItems);
    }

    @Test
    @DisplayName("Baseline 2: Concurrent cancellation requests for the exact same order")
    void testConcurrentCancel_Baseline() throws InterruptedException {
        long userId = 4L;
        long foodId = 1L;

        // Create a sample PENDING order containing 2 units of food ID 1L
        db.update("DELETE FROM cart_items WHERE cart_id = (SELECT id FROM carts WHERE user_id = ?)", userId);
        cartService.addToCart(userId, new AddToCartRequest(foodId, 2));
        var createdOrder = orderService.create(userId, new CreateOrderRequest(
                OrderType.DINE_IN, "B05", null, null, null, PaymentMethod.CASH, "Baseline cancel test"
        ));
        long orderId = createdOrder.id();
        int orderQuantity = db.queryForObject(
                "SELECT SUM(quantity) FROM order_items WHERE order_id = ?", Integer.class, orderId);
        assertEquals(2, orderQuantity);

        int stockBeforeCancel = db.queryForObject("SELECT stock_quantity FROM foods WHERE id = ?", Integer.class, foodId);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch finishLatch = new CountDownLatch(2);

        AtomicInteger cancelSuccess = new AtomicInteger(0);
        AtomicInteger cancelFailure = new AtomicInteger(0);

        for (int i = 0; i < 2; i++) {
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    orderService.cancel(userId, orderId);
                    cancelSuccess.incrementAndGet();
                } catch (Exception e) {
                    cancelFailure.incrementAndGet();
                } finally {
                    finishLatch.countDown();
                }
            });
        }

        readyLatch.await();
        startLatch.countDown();
        finishLatch.await();
        executor.shutdown();

        int restoredStock = db.queryForObject("SELECT stock_quantity FROM foods WHERE id = ?", Integer.class, foodId);
        String finalStatus = db.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, orderId);
        System.out.println("\n==========================================");
        System.out.println("=== BASELINE CANCELLATION RESULT (PHASE 1) ===");
        System.out.println("Stock Before Cancellation: " + stockBeforeCancel);
        System.out.println("Successful Cancellations (200 OK): " + cancelSuccess.get());
        System.out.println("Failed Cancellations: " + cancelFailure.get());
        System.out.println("Stock After Cancellation: " + restoredStock + " (Difference: +" + (restoredStock - stockBeforeCancel) + ")");
        System.out.println("==========================================\n");

        assertEquals(1, cancelSuccess.get());
        assertEquals(1, cancelFailure.get());
        assertEquals("CANCELLED", finalStatus);
        assertEquals(stockBeforeCancel + orderQuantity, restoredStock);
    }
}