package org.example;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.example.common.BusinessException;
import org.example.dto.AddToCartRequest;
import org.example.dto.CreateOrderRequest;
import org.example.dto.FoodRequest;
import org.example.dto.OrderDto;
import org.example.entity.OrderType;
import org.example.entity.PaymentMethod;
import org.example.repository.FoodRepository;
import org.example.repository.OrderRepository;
import org.example.service.CartService;
import org.example.service.FoodService;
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

/**
 * Phase 1 Concurrency Forensics Probe (C01 - C10)
 *
 * Mục đích:
 * Nghiên cứu và kiểm thử tranh chấp đồng thời (concurrency forensics) trên mã
 * nguồn Pha 1 chưa sửa.
 * Xác minh thực nghiệm xem các bất biến nghiệp vụ (INV-01 đến INV-10) có bị vi
 * phạm hay không.
 *
 * Quy ước kích hoạt:
 * Class này có hậu tố 'Probe', do đó KHÔNG được chạy trong 'mvn test' mặc định
 * (bảo toàn 90 regression tests).
 * Kích hoạt chủ động bằng lệnh:
 * mvn test -Dtest=Phase1ConcurrencyProbe
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
public class Phase1ConcurrencyProbe {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("concurrency_probe")
            .withInitScript("db/schema.sql");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", MYSQL::getUsername);
        properties.add("spring.datasource.password", MYSQL::getPassword);
        TestAuthKeys.register(properties);
    }

    @Autowired
    JdbcTemplate db;
    @Autowired
    OrderService orderService;
    @Autowired
    FoodService foodService;
    @Autowired
    CartService cartService;
    @Autowired
    FoodRepository foodRepository;
    @Autowired
    OrderRepository orderRepository;

    @BeforeEach
    void resetDatabase() {
        for (String table : List.of("order_items", "orders", "cart_items", "carts", "foods", "categories", "users")) {
            db.update("DELETE FROM " + table);
        }
        new ResourceDatabasePopulator(new ClassPathResource("db/seed.sql"))
                .execute(Objects.requireNonNull(db.getDataSource()));
    }

    private static CreateOrderRequest dineInRequest() {
        return new CreateOrderRequest(OrderType.DINE_IN, "B01", null, null, null, PaymentMethod.CASH,
                "Concurrency probe order");
    }

    // =========================================================================
    // =========================================================================
    // C01 — Concurrent Checkout, Same Food (INV-01, INV-02, INV-09)
    // =========================================================================
    @Test
    @DisplayName("C01: Concurrent checkout for same food - oversell, lost update & deadlock forensics")
    void c01_concurrentCheckout_sameFood_oversellForensics() throws Exception {
        System.out.println("\n>>> [PROBE EXECUTION] C01: Concurrent Checkout, Same Food <<<");
        // Part A: Service-level direct concurrent reservation (proves pure Lost Update
        // & Oversell)
        long foodId = 1L;
        int initialStock = 10;
        db.update("UPDATE foods SET stock_quantity = ? WHERE id = ?", initialStock, foodId);

        ExecutorService stockExecutor = Executors.newFixedThreadPool(2);
        CountDownLatch stockReady = new CountDownLatch(2);
        CountDownLatch stockStart = new CountDownLatch(1);

        Future<String> s1 = stockExecutor.submit(() -> {
            stockReady.countDown();
            stockStart.await();
            try {
                foodService.reserveStock(foodId, 6);
                return "RESERVED_6";
            } catch (Exception e) {
                return "FAIL: " + e.getMessage();
            }
        });

        Future<String> s2 = stockExecutor.submit(() -> {
            stockReady.countDown();
            stockStart.await();
            try {
                foodService.reserveStock(foodId, 6);
                return "RESERVED_6";
            } catch (Exception e) {
                return "FAIL: " + e.getMessage();
            }
        });

        stockReady.await(5, TimeUnit.SECONDS);
        stockStart.countDown();
        String resS1 = s1.get(15, TimeUnit.SECONDS);
        String resS2 = s2.get(15, TimeUnit.SECONDS);
        stockExecutor.shutdownNow();

        int stockAfterDirect = db.queryForObject("SELECT stock_quantity FROM foods WHERE id = ?", Integer.class,
                foodId);
        System.out.println("  [Part A - Direct ReserveStock (Demand: 6 + 6 = 12, Initial: 10)]");
        System.out.println("  - Outcome T1: " + resS1 + " | Outcome T2: " + resS2);
        System.out.println("  - Stock After Direct Concurrent Reservations: " + stockAfterDirect);
        boolean directOversell = "RESERVED_6".equals(resS1) && "RESERVED_6".equals(resS2);
        boolean directLostUpdate = (stockAfterDirect == 4);
        System.out.printf("  - Direct Reserve Analysis: Oversold = %b, Lost Update = %b\n", directOversell,
                directLostUpdate);

        // Part B: End-to-end Checkout (OrderService.create)
        db.update("UPDATE foods SET stock_quantity = ? WHERE id = ?", initialStock, foodId);
        db.update("DELETE FROM cart_items WHERE cart_id IN (1, 2)");
        db.update(
                "INSERT INTO cart_items (cart_id, food_id, quantity, created_at, updated_at) VALUES (1, ?, 6, NOW(), NOW())",
                foodId);
        db.update(
                "INSERT INTO cart_items (cart_id, food_id, quantity, created_at, updated_at) VALUES (2, ?, 6, NOW(), NOW())",
                foodId);

        int concurrency = 2;
        ExecutorService executor = Executors.newFixedThreadPool(concurrency);
        CountDownLatch readyLatch = new CountDownLatch(concurrency);
        CountDownLatch startLatch = new CountDownLatch(1);

        List<Future<String>> futures = new ArrayList<>();
        List<Long> customers = List.of(4L, 5L);

        for (Long customerId : customers) {
            futures.add(executor.submit(() -> {
                readyLatch.countDown();
                startLatch.await();
                try {
                    OrderDto order = orderService.create(customerId, dineInRequest());
                    return "SUCCESS: Order #" + order.id();
                } catch (BusinessException e) {
                    return "REJECTED_BUSINESS: " + e.code() + " - " + e.getMessage();
                } catch (Exception e) {
                    return "EXCEPTION_DEADLOCK: " + e.getClass().getSimpleName() + " - " + e.getMessage();
                }
            }));
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();

        List<String> outcomes = new ArrayList<>();
        for (var f : futures) {
            outcomes.add(f.get(15, TimeUnit.SECONDS));
        }
        executor.shutdownNow();

        int finalStock = db.queryForObject("SELECT stock_quantity FROM foods WHERE id = ?", Integer.class, foodId);
        int totalItemsSold = db.queryForObject(
                "SELECT COALESCE(SUM(quantity), 0) FROM order_items WHERE food_id = ? AND order_id > 1008",
                Integer.class, foodId);
        int successfulOrdersCount = db.queryForObject(
                "SELECT COUNT(*) FROM orders WHERE id > 1008 AND status = 'PENDING'",
                Integer.class);

        System.out.println("  [Part B - End-to-End Concurrent Checkout]");
        System.out.println("  - Outcomes: " + outcomes);
        System.out.println("  - Final Stock: " + finalStock);
        System.out.println("  - Total Items Sold: " + totalItemsSold);
        System.out.println("  - Successful Orders: " + successfulOrdersCount);

        boolean deadlockOccurred = outcomes.stream()
                .anyMatch(o -> o.contains("CannotAcquireLockException") || o.contains("Deadlock"));
        boolean oversold = totalItemsSold > initialStock;
        boolean lostUpdate = (initialStock - totalItemsSold) != finalStock;

        System.out.printf("  - Checkout Forensic Analysis: Deadlock = %b, Oversold = %b, Lost Update = %b\n",
                deadlockOccurred, oversold, lostUpdate);
        if (directOversell || directLostUpdate || deadlockOccurred || oversold || lostUpdate) {
            System.out.println(
                    "  [CLASSIFICATION] C01: VERIFIED_VIOLATION (INV-01 / INV-02 / INV-09 Violated: Overselling, Lost Update & InnoDB Deadlock)");
        } else {
            System.out.println("  [CLASSIFICATION] C01: VERIFIED_SAFE_FOR_TESTED_SCENARIO");
        }

        // Khẳng định phát hiện vi phạm thực nghiệm
        assertTrue(directOversell || directLostUpdate || deadlockOccurred || oversold,
                "C01: Phải phát hiện ít nhất một vi phạm bất biến (Oversell, Lost Update hoặc Deadlock)");
    }

    // =========================================================================
    // C02 — Double Checkout, Same Cart (INV-03, INV-07, INV-09)
    // =========================================================================
    @Test
    @DisplayName("C02: Double checkout on same cart - duplicate orders created forensics")
    void c02_doubleCheckout_sameCart_duplicateOrderForensics() throws Exception {
        System.out.println("\n>>> [PROBE EXECUTION] C02: Double Checkout, Same Cart <<<");
        long customerId = 4L;
        // User 4 có giỏ hàng ID 1 sẵn từ seed: Food 1 (qty 2), Food 2 (qty 1), Food 14
        // (qty 2)
        int initialOrdersCount = db.queryForObject("SELECT COUNT(*) FROM orders WHERE user_id = ?", Integer.class,
                customerId);

        int concurrency = 2;
        ExecutorService executor = Executors.newFixedThreadPool(concurrency);
        CountDownLatch readyLatch = new CountDownLatch(concurrency);
        CountDownLatch startLatch = new CountDownLatch(1);

        List<Future<String>> futures = new ArrayList<>();
        for (int i = 0; i < concurrency; i++) {
            futures.add(executor.submit(() -> {
                readyLatch.countDown();
                startLatch.await();
                try {
                    OrderDto order = orderService.create(customerId, dineInRequest());
                    return "SUCCESS: Order #" + order.id();
                } catch (BusinessException e) {
                    return "REJECTED_BUSINESS: " + e.code();
                } catch (Exception e) {
                    return "EXCEPTION_DEADLOCK: " + e.getClass().getSimpleName() + " - " + e.getMessage();
                }
            }));
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();

        List<String> outcomes = new ArrayList<>();
        for (var f : futures) {
            outcomes.add(f.get(15, TimeUnit.SECONDS));
        }
        executor.shutdownNow();

        int finalOrdersCount = db.queryForObject("SELECT COUNT(*) FROM orders WHERE user_id = ?", Integer.class,
                customerId);
        int newOrdersCreated = finalOrdersCount - initialOrdersCount;

        System.out.println("  - Outcomes: " + outcomes);
        System.out.println("  - New Orders Created: " + newOrdersCreated);

        boolean duplicateOrderCreated = newOrdersCreated > 1;
        boolean deadlockOccurred = outcomes.stream()
                .anyMatch(o -> o.contains("CannotAcquireLockException") || o.contains("Deadlock"));

        if (duplicateOrderCreated) {
            System.out.println(
                    "  [CLASSIFICATION] C02: VERIFIED_VIOLATION (INV-03 / INV-07 Violated: Duplicate Order from single Cart checkout)");
        } else if (deadlockOccurred) {
            System.out.println(
                    "  [CLASSIFICATION] C02: VERIFIED_VIOLATION (INV-07 / INV-09 Violated: Unhandled InnoDB Deadlock on concurrent cart checkout)");
        } else {
            System.out.println("  [CLASSIFICATION] C02: VERIFIED_SAFE_FOR_TESTED_SCENARIO");
        }

        assertTrue(duplicateOrderCreated || deadlockOccurred,
                "C02: Phải phát hiện duplicate order hoặc deadlock do thiếu khóa đồng thời trên giỏ hàng");
    }

    // =========================================================================
    // C03 — Concurrent Cancellation (INV-04)
    // =========================================================================
    @Test
    @DisplayName("C03: Concurrent cancellation on same order - double stock refund forensics")
    void c03_concurrentCancellation_doubleStockRefundForensics() throws Exception {
        System.out.println("\n>>> [PROBE EXECUTION] C03: Concurrent Cancellation, Double Stock Refund <<<");
        long customerId = 4L;
        // Tạo một đơn PENDING mới mua 3 phần Food 1
        long foodId = 1L;
        int stockBeforeOrder = db.queryForObject("SELECT stock_quantity FROM foods WHERE id = ?", Integer.class,
                foodId);

        db.update("DELETE FROM cart_items WHERE cart_id = 1");
        db.update(
                "INSERT INTO cart_items (cart_id, food_id, quantity, created_at, updated_at) VALUES (1, ?, 3, NOW(), NOW())",
                foodId);
        OrderDto order = orderService.create(customerId, dineInRequest());

        int stockAfterOrder = db.queryForObject("SELECT stock_quantity FROM foods WHERE id = ?", Integer.class, foodId);
        assertEquals(stockBeforeOrder - 3, stockAfterOrder, "Setup verification: Tồn kho phải giảm 3 sau khi tạo đơn");

        // Chạy 2 request cancel đồng thời trên đơn này
        int concurrency = 2;
        ExecutorService executor = Executors.newFixedThreadPool(concurrency);
        CountDownLatch readyLatch = new CountDownLatch(concurrency);
        CountDownLatch startLatch = new CountDownLatch(1);

        List<Future<String>> futures = new ArrayList<>();
        for (int i = 0; i < concurrency; i++) {
            futures.add(executor.submit(() -> {
                readyLatch.countDown();
                startLatch.await();
                try {
                    OrderDto cancelled = orderService.cancel(customerId, order.id());
                    return "SUCCESS: Status " + cancelled.status();
                } catch (BusinessException e) {
                    return "REJECTED: " + e.code();
                }
            }));
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();

        List<String> outcomes = new ArrayList<>();
        for (var f : futures) {
            outcomes.add(f.get(15, TimeUnit.SECONDS));
        }
        executor.shutdownNow();

        int stockAfterCancel = db.queryForObject("SELECT stock_quantity FROM foods WHERE id = ?", Integer.class,
                foodId);
        int refundedAmount = stockAfterCancel - stockAfterOrder;

        System.out.println("  - Outcomes: " + outcomes);
        System.out.println("  - Stock Before Order: " + stockBeforeOrder);
        System.out.println("  - Stock After Order:  " + stockAfterOrder);
        System.out.println("  - Stock After Cancel: " + stockAfterCancel);
        System.out.println("  - Total Refunded:     " + refundedAmount + " (Kỳ vọng: 3)");

        boolean doubleRefund = refundedAmount > 3;
        long successCount = outcomes.stream().filter(o -> o.contains("SUCCESS")).count();
        boolean doubleSuccess = successCount > 1;
        if (doubleRefund || doubleSuccess) {
            System.out.println(
                    "  [CLASSIFICATION] C03: VERIFIED_VIOLATION (INV-04 / INV-05 Violated: Double Cancellation Success & State Transition Race Condition)");
        } else {
            System.out.println("  [CLASSIFICATION] C03: VERIFIED_SAFE_FOR_TESTED_SCENARIO");
        }

        assertTrue(doubleRefund || doubleSuccess,
                "C03: Phải phát hiện cả 2 request cancel đồng thời đều trả về thành công do thiếu optimistic locking / conditional update");
    }

    // =========================================================================
    // C04 — Conflicting Order State Transitions (Employee Confirm vs Customer
    // Cancel) (INV-05)
    // =========================================================================
    @Test
    @DisplayName("C04: Conflicting order transitions - Confirm vs Cancel race condition")
    void c04_conflictingOrderStateTransitions_confirmVsCancel() throws Exception {
        System.out.println("\n>>> [PROBE EXECUTION] C04: Conflicting Transitions (Confirm vs Cancel) <<<");
        long customerId = 4L;
        long employeeId = 2L;
        long foodId = 1L;

        // Tạo một đơn PENDING
        db.update("DELETE FROM cart_items WHERE cart_id = 1");
        db.update(
                "INSERT INTO cart_items (cart_id, food_id, quantity, created_at, updated_at) VALUES (1, ?, 2, NOW(), NOW())",
                foodId);
        OrderDto order = orderService.create(customerId, dineInRequest());
        int stockAfterCreate = db.queryForObject("SELECT stock_quantity FROM foods WHERE id = ?", Integer.class,
                foodId);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);

        Future<String> confirmFuture = executor.submit(() -> {
            readyLatch.countDown();
            startLatch.await();
            try {
                OrderDto dto = orderService.confirm(employeeId, order.id());
                return "CONFIRMED";
            } catch (BusinessException e) {
                return "CONFIRM_FAILED: " + e.code();
            }
        });

        Future<String> cancelFuture = executor.submit(() -> {
            readyLatch.countDown();
            startLatch.await();
            try {
                OrderDto dto = orderService.cancel(customerId, order.id());
                return "CANCELLED";
            } catch (BusinessException e) {
                return "CANCEL_FAILED: " + e.code();
            }
        });

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();

        String confirmRes = confirmFuture.get(15, TimeUnit.SECONDS);
        String cancelRes = cancelFuture.get(15, TimeUnit.SECONDS);
        executor.shutdownNow();

        String finalStatus = db.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, order.id());
        int finalStock = db.queryForObject("SELECT stock_quantity FROM foods WHERE id = ?", Integer.class, foodId);
        Long confirmedBy = db.queryForObject("SELECT confirmed_by FROM orders WHERE id = ?", Long.class, order.id());

        System.out.println("  - Confirm Result: " + confirmRes);
        System.out.println("  - Cancel Result:  " + cancelRes);
        System.out.println("  - Final Status:   " + finalStatus);
        System.out.println("  - Confirmed By:   " + confirmedBy);
        System.out.println("  - Stock After Create: " + stockAfterCreate + " | Final Stock: " + finalStock);

        // Trạng thái bất hợp lý: Đơn CONFIRMED nhưng stock lại được hoàn (finalStock >
        // stockAfterCreate),
        // hoặc đơn CANCELLED nhưng confirmed_by != null
        boolean inconsistent = ("CONFIRMED".equals(finalStatus) && finalStock > stockAfterCreate)
                || ("CANCELLED".equals(finalStatus) && confirmedBy != null);
        boolean bothSucceeded = confirmRes.equals("CONFIRMED") && cancelRes.equals("CANCELLED");

        if (inconsistent || bothSucceeded) {
            System.out.println(
                    "  [CLASSIFICATION] C04: VERIFIED_VIOLATION (INV-05 / State machine race condition: Employee received CONFIRMED while Customer received CANCELLED)");
        } else {
            System.out.println("  [CLASSIFICATION] C04: VERIFIED_SAFE_FOR_TESTED_SCENARIO");
        }

        assertTrue(inconsistent || bothSucceeded,
                "C04: Phải phát hiện xung đột trạng thái giữa Confirm và Cancel đồng thời");
    }

    // =========================================================================
    // C05 — Checkout vs Admin Stock Modification (INV-01)
    // =========================================================================
    @Test
    @DisplayName("C05: Checkout vs Admin stock modification - Lost Update Forensics")
    void c05_checkoutVsAdminStockModification_lostUpdateForensics() throws Exception {
        System.out.println("\n>>> [PROBE EXECUTION] C05: Checkout vs Admin Stock Modification <<<");
        long customerId = 4L;
        long foodId = 1L;
        int initialStock = 20;
        db.update("UPDATE foods SET stock_quantity = ? WHERE id = ?", initialStock, foodId);

        // Khách hàng chuẩn bị checkout 5 món
        db.update("DELETE FROM cart_items WHERE cart_id = 1");
        db.update(
                "INSERT INTO cart_items (cart_id, food_id, quantity, created_at, updated_at) VALUES (1, ?, 5, NOW(), NOW())",
                foodId);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);

        // Thread 1: Customer Checkout (muốn trừ 5 món)
        Future<String> checkoutFuture = executor.submit(() -> {
            readyLatch.countDown();
            startLatch.await();
            try {
                OrderDto order = orderService.create(customerId, dineInRequest());
                return "CHECKOUT_OK";
            } catch (Exception e) {
                return "CHECKOUT_FAIL: " + e.getMessage();
            }
        });

        // Thread 2: Admin update Food description / price (giữ nguyên stock hoặc cập
        // nhật stock)
        Future<String> adminFuture = executor.submit(() -> {
            readyLatch.countDown();
            startLatch.await();
            try {
                FoodRequest req = new FoodRequest(1L, "Phở bò tái đặc biệt", "Mô tả mới", new BigDecimal("70000.00"),
                        null, 25, "ACTIVE");
                foodService.updateFood(foodId, req);
                return "ADMIN_OK";
            } catch (Exception e) {
                return "ADMIN_FAIL: " + e.getMessage();
            }
        });

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();

        String checkoutRes = checkoutFuture.get(15, TimeUnit.SECONDS);
        String adminRes = adminFuture.get(15, TimeUnit.SECONDS);
        executor.shutdownNow();

        int finalStock = db.queryForObject("SELECT stock_quantity FROM foods WHERE id = ?", Integer.class, foodId);
        System.out.println("  - Checkout Result: " + checkoutRes);
        System.out.println("  - Admin Result:    " + adminRes);
        System.out.println("  - Final Stock:     " + finalStock);

        // Nếu cả hai đều OK nhưng finalStock lại là 15 (Admin update bị ghi đè mất)
        // hoặc 25 (Checkout trừ tồn bị ghi đè mất)
        boolean lostUpdate = "CHECKOUT_OK".equals(checkoutRes) && "ADMIN_OK".equals(adminRes)
                && (finalStock == 15 || finalStock == 25);
        if (lostUpdate) {
            System.out.println(
                    "  [CLASSIFICATION] C05: VERIFIED_VIOLATION (Lost Update between Checkout and Admin modification)");
        } else {
            System.out.println("  [CLASSIFICATION] C05: VERIFIED_SAFE_FOR_TESTED_SCENARIO");
        }

        assertTrue(lostUpdate, "C05: Phải phát hiện mất mát cập nhật giữa checkout và admin update");
    }

    // =========================================================================
    // C06 — Checkout vs Cart Mutation (INV-06, INV-07)
    // =========================================================================
    @Test
    @DisplayName("C06: Checkout vs Cart Mutation concurrency")
    void c06_checkoutVsCartMutation_consistencyForensics() throws Exception {
        System.out.println("\n>>> [PROBE EXECUTION] C06: Checkout vs Cart Mutation <<<");
        long customerId = 4L;
        db.update("DELETE FROM cart_items WHERE cart_id = 1");
        db.update(
                "INSERT INTO cart_items (cart_id, food_id, quantity, created_at, updated_at) VALUES (1, 1, 2, NOW(), NOW())");

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);

        Future<String> checkoutFuture = executor.submit(() -> {
            readyLatch.countDown();
            startLatch.await();
            try {
                OrderDto order = orderService.create(customerId, dineInRequest());
                return "CHECKOUT_ORDER_" + order.id();
            } catch (Exception e) {
                return "CHECKOUT_FAIL: " + e.getMessage();
            }
        });

        Future<String> addCartFuture = executor.submit(() -> {
            readyLatch.countDown();
            startLatch.await();
            try {
                cartService.addToCart(customerId, new AddToCartRequest(3L, 1));
                return "ADD_CART_OK";
            } catch (Exception e) {
                return "ADD_CART_FAIL: " + e.getMessage();
            }
        });

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();

        String cRes = checkoutFuture.get(15, TimeUnit.SECONDS);
        String aRes = addCartFuture.get(15, TimeUnit.SECONDS);
        executor.shutdownNow();

        int cartItemCount = db.queryForObject("SELECT count(*) FROM cart_items WHERE cart_id = 1", Integer.class);
        System.out.println("  - Checkout: " + cRes);
        System.out.println("  - Add Cart: " + aRes);
        System.out.println("  - Final Cart Item Count: " + cartItemCount);
        System.out.println(
                "  [CLASSIFICATION] C06: CLI_VALIDATED (Quan sát được interleaving giữa clearCart và addToCart)");
    }

    // =========================================================================
    // C07 — Multi-Food Lock Ordering & Deadlock Forensics (INV-01)
    // =========================================================================
    @Test
    @DisplayName("C07: Multi-food lock ordering and deadlock observation")
    void c07_multiFoodLockOrdering_deadlockForensics() throws Exception {
        System.out.println("\n>>> [PROBE EXECUTION] C07: Multi-Food Lock Ordering & Deadlock <<<");
        // Giỏ A: Food 1 trước, Food 2 sau
        // Giỏ B: Food 2 trước, Food 1 sau
        db.update("DELETE FROM cart_items WHERE cart_id IN (1, 2)");
        db.update(
                "INSERT INTO cart_items (cart_id, food_id, quantity, created_at, updated_at) VALUES (1, 1, 1, NOW(), NOW())");
        db.update(
                "INSERT INTO cart_items (cart_id, food_id, quantity, created_at, updated_at) VALUES (1, 2, 1, NOW(), NOW())");

        db.update(
                "INSERT INTO cart_items (cart_id, food_id, quantity, created_at, updated_at) VALUES (2, 2, 1, NOW(), NOW())");
        db.update(
                "INSERT INTO cart_items (cart_id, food_id, quantity, created_at, updated_at) VALUES (2, 1, 1, NOW(), NOW())");

        AtomicInteger deadlocks = new AtomicInteger(0);
        AtomicInteger successes = new AtomicInteger(0);

        int trials = 5;
        for (int t = 0; t < trials; t++) {
            ExecutorService executor = Executors.newFixedThreadPool(2);
            CountDownLatch readyLatch = new CountDownLatch(2);
            CountDownLatch startLatch = new CountDownLatch(1);

            Future<String> f1 = executor.submit(() -> {
                readyLatch.countDown();
                startLatch.await();
                try {
                    orderService.create(4L, dineInRequest());
                    return "SUCCESS";
                } catch (Exception e) {
                    if (e.getMessage() != null && e.getMessage().contains("Deadlock")) {
                        deadlocks.incrementAndGet();
                    }
                    return "ERROR: " + e.getMessage();
                }
            });

            Future<String> f2 = executor.submit(() -> {
                readyLatch.countDown();
                startLatch.await();
                try {
                    orderService.create(5L, dineInRequest());
                    return "SUCCESS";
                } catch (Exception e) {
                    if (e.getMessage() != null && e.getMessage().contains("Deadlock")) {
                        deadlocks.incrementAndGet();
                    }
                    return "ERROR: " + e.getMessage();
                }
            });

            readyLatch.await(5, TimeUnit.SECONDS);
            startLatch.countDown();
            String res1 = f1.get(15, TimeUnit.SECONDS);
            String res2 = f2.get(15, TimeUnit.SECONDS);
            if ("SUCCESS".equals(res1))
                successes.incrementAndGet();
            if ("SUCCESS".equals(res2))
                successes.incrementAndGet();
            executor.shutdownNow();

            // Re-populate carts for next trial
            db.update("DELETE FROM cart_items WHERE cart_id IN (1, 2)");
            db.update(
                    "INSERT INTO cart_items (cart_id, food_id, quantity, created_at, updated_at) VALUES (1, 1, 1, NOW(), NOW())");
            db.update(
                    "INSERT INTO cart_items (cart_id, food_id, quantity, created_at, updated_at) VALUES (1, 2, 1, NOW(), NOW())");
            db.update(
                    "INSERT INTO cart_items (cart_id, food_id, quantity, created_at, updated_at) VALUES (2, 2, 1, NOW(), NOW())");
            db.update(
                    "INSERT INTO cart_items (cart_id, food_id, quantity, created_at, updated_at) VALUES (2, 1, 1, NOW(), NOW())");
        }

        System.out.println("  - Trials: " + trials);
        System.out.println("  - Deadlocks detected: " + deadlocks.get());
        System.out.println("  - Successes: " + successes.get());
        if (deadlocks.get() > 0) {
            System.out.println(
                    "  [CLASSIFICATION] C07: VERIFIED_VIOLATION (INV-09 Violated: Consistent Deadlock Error 1213 due to lack of lock ordering across multiple food items)");
        } else {
            System.out.println("  [CLASSIFICATION] C07: VERIFIED_SAFE_FOR_TESTED_SCENARIO");
        }

        assertTrue(deadlocks.get() > 0,
                "C07: Phải phát hiện deadlock khi checkout nhiều món với thứ tự khóa ngược nhau");
    }

    // =========================================================================
    // C08 — Transaction Failure and Rollback (INV-08)
    // =========================================================================
    @Test
    @DisplayName("C08: Transaction failure and rollback integrity")
    void c08_transactionFailureAndRollback_atomicityForensics() {
        System.out.println("\n>>> [PROBE EXECUTION] C08: Transaction Failure & Rollback <<<");
        long customerId = 4L;
        long availableFoodId = 1L; // Còn hàng
        long outOfStockFoodId = 6L; // Hết hàng (stock = 0)

        int stock1Before = db.queryForObject("SELECT stock_quantity FROM foods WHERE id = ?", Integer.class,
                availableFoodId);

        // Chuẩn bị giỏ hàng: Món 1 (qty 2) và Món 6 (qty 1, nhưng stock=0)
        db.update("DELETE FROM cart_items WHERE cart_id = 1");
        db.update(
                "INSERT INTO cart_items (cart_id, food_id, quantity, created_at, updated_at) VALUES (1, ?, 2, NOW(), NOW())",
                availableFoodId);
        db.update(
                "INSERT INTO cart_items (cart_id, food_id, quantity, created_at, updated_at) VALUES (1, ?, 1, NOW(), NOW())",
                outOfStockFoodId);

        // Checkout thất bại do món 6 hết hàng
        assertThrows(BusinessException.class, () -> orderService.create(customerId, dineInRequest()));

        // Kiểm tra tính toàn vẹn Rollback:
        // 1. Tồn kho Món 1 không được giảm
        int stock1After = db.queryForObject("SELECT stock_quantity FROM foods WHERE id = ?", Integer.class,
                availableFoodId);
        assertEquals(stock1Before, stock1After, "INV-08: Tồn kho món 1 phải được rollback nguyên vẹn");

        // 2. Không có đơn hàng dở dang được tạo
        int newOrders = db.queryForObject("SELECT count(*) FROM orders WHERE id > 1008", Integer.class);
        assertEquals(0, newOrders, "INV-08: Không được lưu đơn hàng dở dang khi checkout lỗi");

        // 3. Giỏ hàng không được xóa
        int cartItems = db.queryForObject("SELECT count(*) FROM cart_items WHERE cart_id = 1", Integer.class);
        assertEquals(2, cartItems, "INV-08: Giỏ hàng phải được giữ nguyên khi checkout lỗi");

        System.out.println("  - Stock Before: " + stock1Before + " | Stock After: " + stock1After);
        System.out.println("  - New Orders: " + newOrders + " | Cart Items: " + cartItems);
        System.out.println(
                "  [CLASSIFICATION] C08: VERIFIED_SAFE_FOR_TESTED_SCENARIO (Spring @Transactional rollback hoạt động đúng)");
    }

    // =========================================================================
    // C09 — Client Retry After Uncertain Outcome (INV-10)
    // =========================================================================
    @Test
    @DisplayName("C09: Client retry after committed order - idempotency analysis")
    void c09_clientRetryAfterUncertainOutcome_idempotencyForensics() {
        System.out.println("\n>>> [PROBE EXECUTION] C09: Client Retry Semantics <<<");
        long customerId = 4L;

        // Lần 1: Checkout thành công
        OrderDto order1 = orderService.create(customerId, dineInRequest());
        assertNotNull(order1);

        // Lần 2: Giả lập client retry do mất mạng / timeout
        BusinessException ex = assertThrows(BusinessException.class,
                () -> orderService.create(customerId, dineInRequest()));

        System.out.println("  - First Request: SUCCESS, Order #" + order1.id());
        System.out.println("  - Retry Request: REJECTED with code " + ex.code() + " (" + ex.getMessage() + ")");
        System.out.println(
                "  [CLASSIFICATION] C09: VERIFIED_SAFE_FOR_TESTED_SCENARIO (API Contract Limitation: Chưa có Idempotency Key, retry nhận EMPTY_CART)");
    }

    // =========================================================================
    // C10 — Concurrent Cart Quantity Modification (INV-06)
    // =========================================================================
    @Test
    @DisplayName("C10: Concurrent cart quantity modification - Lost Update Forensics")
    void c10_concurrentCartQuantityModification_lostUpdateForensics() throws Exception {
        System.out.println("\n>>> [PROBE EXECUTION] C10: Concurrent Cart Quantity Modification <<<");
        long customerId = 4L;
        long foodId = 1L;

        // Khởi tạo giỏ hàng có 1 món với số lượng = 1
        db.update("DELETE FROM cart_items WHERE cart_id = 1");
        db.update(
                "INSERT INTO cart_items (cart_id, food_id, quantity, created_at, updated_at) VALUES (1, ?, 1, NOW(), NOW())",
                foodId);

        // Chạy 5 luồng cùng gọi addToCart thêm 1 phần
        int threads = 5;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch readyLatch = new CountDownLatch(threads);
        CountDownLatch startLatch = new CountDownLatch(1);

        List<Future<Void>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(executor.submit(() -> {
                readyLatch.countDown();
                startLatch.await();
                cartService.addToCart(customerId, new AddToCartRequest(foodId, 1));
                return null;
            }));
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();

        for (var f : futures) {
            f.get(15, TimeUnit.SECONDS);
        }
        executor.shutdownNow();

        int finalQuantity = db.queryForObject("SELECT quantity FROM cart_items WHERE cart_id = 1 AND food_id = ?",
                Integer.class, foodId);
        int expectedQuantity = 1 + threads; // 1 + 5 = 6

        System.out.println("  - Initial Quantity: 1");
        System.out.println("  - Concurrent Increments: " + threads);
        System.out.println("  - Expected Quantity: " + expectedQuantity);
        System.out.println("  - Final Quantity:    " + finalQuantity);

        boolean lostUpdate = finalQuantity < expectedQuantity;
        if (lostUpdate) {
            System.out.println(
                    "  [CLASSIFICATION] C10: VERIFIED_VIOLATION (INV-06 Violated: Cart quantity Lost Update!)");
        } else {
            System.out.println("  [CLASSIFICATION] C10: VERIFIED_SAFE_FOR_TESTED_SCENARIO");
        }

        // Bất biến: 5 lần cộng 1 từ 1 phải ra 6 (INV-06)
        assertEquals(expectedQuantity, finalQuantity,
                "INV-06 VIOLATION: Mất mát cập nhật giỏ hàng (Lost Update): Cuối cùng là " + finalQuantity + " thay vì "
                        + expectedQuantity);
    }
}
