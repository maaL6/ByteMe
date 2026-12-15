package org.example;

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

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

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
        int initialStockK = 5;
        List<Long> customerUserIds = List.of(4L, 5L, 6L, 7L, 8L);
        int threadsN = customerUserIds.size();

        // 1. Set initial food stock to K = 5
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
        AtomicInteger failureCount = new AtomicInteger(0);

        for (Long userId : customerUserIds) {
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await(); // Synchronized execution start
                    orderService.create(userId, new CreateOrderRequest(
                            OrderType.DINE_IN, "B05", null, null, null, PaymentMethod.CASH, "Baseline checkout test"
                    ));
                    successCount.incrementAndGet();
                } catch (Exception e) {
                    failureCount.incrementAndGet();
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
        int totalOrdersCreated = db.queryForObject("SELECT COUNT(*) FROM orders", Integer.class);

        System.out.println("\n==========================================");
        System.out.println("=== BASELINE CHECKOUT RESULT (PHASE 1) ===");
        System.out.println("Initial Stock (K): " + initialStockK);
        System.out.println("Concurrent Checkout Threads (N): " + threadsN);
        System.out.println("Successful Checkouts (Returned DTO): " + successCount.get());
        System.out.println("Failed Checkouts (Exceptions): " + failureCount.get());
        System.out.println("Total Orders Created in DB: " + totalOrdersCreated);
        System.out.println("Remaining Stock in DB: " + finalStock);
        System.out.println("==========================================\n");
    }

    @Test
    @DisplayName("Baseline 2: Concurrent cancellation requests for the exact same order")
    void testConcurrentCancel_Baseline() throws InterruptedException {
        long userId = 4L;
        long foodId = 1L;

        // Create a sample PENDING order containing 2 units of food ID 1L
        cartService.addToCart(userId, new AddToCartRequest(foodId, 2));
        var createdOrder = orderService.create(userId, new CreateOrderRequest(
                OrderType.DINE_IN, "B05", null, null, null, PaymentMethod.CASH, "Baseline cancel test"
        ));
        long orderId = createdOrder.id();

        int stockBeforeCancel = db.queryForObject("SELECT stock_quantity FROM foods WHERE id = ?", Integer.class, foodId);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch finishLatch = new CountDownLatch(2);

        AtomicInteger cancelSuccess = new AtomicInteger(0);
        AtomicInteger cancelFailure = new AtomicInteger(0);

        for (int i = 0; i < 2; i++) {
            executor.submit(() -> {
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

        startLatch.countDown();
        finishLatch.await();
        executor.shutdown();

        int restoredStock = db.queryForObject("SELECT stock_quantity FROM foods WHERE id = ?", Integer.class, foodId);
        System.out.println("\n==========================================");
        System.out.println("=== BASELINE CANCELLATION RESULT (PHASE 1) ===");
        System.out.println("Stock Before Cancellation: " + stockBeforeCancel);
        System.out.println("Successful Cancellations (200 OK): " + cancelSuccess.get());
        System.out.println("Failed Cancellations: " + cancelFailure.get());
        System.out.println("Stock After Cancellation: " + restoredStock + " (Difference: +" + (restoredStock - stockBeforeCancel) + ")");
        System.out.println("==========================================\n");
    }
}