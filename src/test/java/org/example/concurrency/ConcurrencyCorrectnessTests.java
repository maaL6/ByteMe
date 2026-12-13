package org.example.concurrency;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.TestAuthKeys;
import org.example.common.BusinessException;
import org.example.dto.AddToCartRequest;
import org.example.dto.CreateOrderRequest;
import org.example.dto.OrderDto;
import org.example.entity.OrderType;
import org.example.entity.PaymentMethod;
import org.example.service.CartService;
import org.example.service.OrderService;
import org.example.service.TokenIssuer;
import org.example.shared.api.AuthenticatedUser;
import org.example.shared.api.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class ConcurrencyCorrectnessTests {

    private static final Logger log = LoggerFactory.getLogger(ConcurrencyCorrectnessTests.class);
    private static final String DUMMY_BCRYPT = "$2b$10$G62Lilvg88zuj9uaBhyVS.6353AW89LP/D3PEnYridbRObApk.MfW";

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("concurrency_correctness");

    @DynamicPropertySource
    static void databaseAndKeys(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", MYSQL::getUsername);
        properties.add("spring.datasource.password", MYSQL::getPassword);
        TestAuthKeys.register(properties);
    }

    @Autowired JdbcTemplate db;
    @Autowired TestRestTemplate rest;
    @Autowired ObjectMapper json;
    @Autowired TokenIssuer tokenIssuer;
    @Autowired CartService cartService;
    @Autowired OrderService orderService;

    @BeforeEach
    void resetDatabase() {
        for (String table : List.of("order_items", "orders", "cart_items", "carts", "foods", "categories", "users")) {
            db.update("DELETE FROM " + table);
        }
        new ResourceDatabasePopulator(new ClassPathResource("db/seed.sql"))
                .execute(Objects.requireNonNull(db.getDataSource()));
    }

    @Test
    void c01_concurrentCheckoutsCompeteForLimitedStockWithoutOverselling() throws Exception {
        final int threads = 20;
        final int initialStock = 10;
        db.update("UPDATE foods SET stock_quantity = ? WHERE id = 1", initialStock);
        long initialVersion = versionOfFood(1L);

        List<Long> customerIds = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            long uid = 101L + i;
            insertCustomer(uid);
            cartService.addToCart(uid, new AddToCartRequest(1L, 1));
            customerIds.add(uid);
        }
        int baselineOrders = countOrders();

        List<Callable<HttpOutcome>> tasks = new ArrayList<>();
        for (long uid : customerIds) {
            String jwt = tokenFor(uid, Role.CUSTOMER);
            tasks.add(() -> postOrder(jwt));
        }

        List<HttpOutcome> outcomes = runConcurrently(tasks);
        long created = outcomes.stream().filter(o -> o.status == 201).count();
        long insufficient = outcomes.stream().filter(o -> o.status == 409 && "INSUFFICIENT_STOCK".equals(o.code)).count();
        long serverErrors = outcomes.stream().filter(o -> o.status >= 500).count();

        log.info("C01 result: threads={}, initialStock={}, created201={}, insufficient409={}, server5xx={}, finalStock={}",
                threads, initialStock, created, insufficient, serverErrors, stockOf(1L));

        assertEquals(0, serverErrors, "Unexpected 5xx responses: " + outcomes);
        assertEquals(initialStock, created);
        assertEquals(threads - initialStock, insufficient);
        assertEquals(0, stockOf(1L));
        assertEquals(initialVersion + initialStock, versionOfFood(1L));
        assertEquals(baselineOrders + initialStock, countOrders());

        Integer soldUnits = db.queryForObject(
                "SELECT COALESCE(SUM(oi.quantity), 0) FROM order_items oi JOIN orders o ON o.id = oi.order_id WHERE o.user_id >= 101",
                Integer.class);
        assertEquals(initialStock, soldUnits);
    }

    @Test
    void c02_concurrentDoubleCheckoutOnSameCartCreatesExactlyOneOrder() throws Exception {
        final int threads = 10;
        int stock1Before = stockOf(1L);
        int stock2Before = stockOf(2L);
        int stock14Before = stockOf(14L);
        int ordersBefore = countOrdersForUser(4L);
        String jwt = tokenFor(4L, Role.CUSTOMER);

        List<Callable<HttpOutcome>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(() -> postOrder(jwt));
        }

        List<HttpOutcome> outcomes = runConcurrently(tasks);
        long created = outcomes.stream().filter(o -> o.status == 201).count();
        long emptyCart = outcomes.stream().filter(o -> o.status == 400 && "EMPTY_CART".equals(o.code)).count();
        long serverErrors = outcomes.stream().filter(o -> o.status >= 500).count();

        log.info("C02 result: threads={}, created201={}, emptyCart400={}, server5xx={}",
                threads, created, emptyCart, serverErrors);

        assertEquals(0, serverErrors, "Unexpected 5xx responses: " + outcomes);
        assertEquals(1, created);
        assertEquals(threads - 1, emptyCart);
        assertEquals(ordersBefore + 1, countOrdersForUser(4L));
        // Seeded cart 1 for user 4 has food 1 (qty 2), food 2 (qty 1), food 14 (qty 2).
        assertEquals(stock1Before - 2, stockOf(1L));
        assertEquals(stock2Before - 1, stockOf(2L));
        assertEquals(stock14Before - 2, stockOf(14L));
        assertEquals(0, countCartItemsForUser(4L));
    }

    @Test
    void c03_concurrentCancellationsOnSamePendingOrderRestoreStockOnce() throws Exception {
        final int threads = 5;
        int stock1Before = stockOf(1L);
        int stock5Before = stockOf(5L);
        String jwt = tokenFor(4L, Role.CUSTOMER);

        List<Callable<HttpOutcome>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(() -> exchange("DELETE", "/api/orders/1001", null, jwt, null));
        }

        List<HttpOutcome> outcomes = runConcurrently(tasks);
        long ok = outcomes.stream().filter(o -> o.status == 200).count();
        long invalidTransition = outcomes.stream()
                .filter(o -> o.status == 409 && "INVALID_ORDER_TRANSITION".equals(o.code)).count();
        long serverErrors = outcomes.stream().filter(o -> o.status >= 500).count();

        log.info("C03 result: threads={}, cancelled200={}, invalidTransition409={}, server5xx={}",
                threads, ok, invalidTransition, serverErrors);

        assertEquals(0, serverErrors, "Unexpected 5xx responses: " + outcomes);
        assertEquals(1, ok);
        assertEquals(threads - 1, invalidTransition);
        assertEquals("CANCELLED", db.queryForObject("SELECT status FROM orders WHERE id = 1001", String.class));
        assertNotNull(db.queryForObject("SELECT cancelled_at FROM orders WHERE id = 1001", java.sql.Timestamp.class));
        // Order 1001 has food 1 (qty 2) and food 5 (qty 2).
        assertEquals(stock1Before + 2, stockOf(1L));
        assertEquals(stock5Before + 2, stockOf(5L));
    }

    @Test
    void c04_confirmVsCustomerCancelAndEmployeeCancelAuditPreservation() throws Exception {
        String customerJwt = tokenFor(4L, Role.CUSTOMER);
        String employeeJwt = tokenFor(2L, Role.EMPLOYEE);

        int customerWins = 0;
        int employeeWins = 0;

        for (int trial = 0; trial < 5; trial++) {
            db.update("DELETE FROM cart_items WHERE cart_id = 1");
            cartService.addToCart(4L, new AddToCartRequest(1L, 1));
            int stockBefore = stockOf(1L);
            OrderDto created = orderService.create(4L, new CreateOrderRequest(
                    OrderType.DINE_IN, "T01", null, null, null, PaymentMethod.CASH, null));
            assertEquals(stockBefore - 1, stockOf(1L));

            List<HttpOutcome> outcomes = runConcurrently(List.of(
                    () -> exchange("POST", "/api/orders/" + created.id() + "/confirm", null, employeeJwt, null),
                    () -> exchange("DELETE", "/api/orders/" + created.id(), null, customerJwt, null)));

            HttpOutcome confirmOutcome = outcomes.get(0);
            HttpOutcome cancelOutcome = outcomes.get(1);
            assertTrue(confirmOutcome.status < 500 && cancelOutcome.status < 500);
            assertEquals(1, (confirmOutcome.status == 200 ? 1 : 0) + (cancelOutcome.status == 200 ? 1 : 0));

            if (confirmOutcome.status == 200) {
                employeeWins++;
                assertEquals(409, cancelOutcome.status);
                assertEquals("INVALID_ORDER_TRANSITION", cancelOutcome.code);
                assertEquals("CONFIRMED", db.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, created.id()));
                assertEquals(2L, db.queryForObject("SELECT confirmed_by FROM orders WHERE id = ?", Long.class, created.id()));
                assertEquals(stockBefore - 1, stockOf(1L));
            } else {
                customerWins++;
                assertEquals(200, cancelOutcome.status);
                assertEquals(409, confirmOutcome.status);
                assertEquals("INVALID_ORDER_TRANSITION", confirmOutcome.code);
                assertEquals("CANCELLED", db.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, created.id()));
                assertNull(db.queryForObject("SELECT confirmed_by FROM orders WHERE id = ?", Long.class, created.id()));
                assertEquals(stockBefore, stockOf(1L));
            }
        }
        log.info("C04 Part A result: employeeWins={}, customerWins={}", employeeWins, customerWins);

        // Part B: Employee cancels CONFIRMED order 1002 and concurrently cancels PROCESSING order 1003.
        int stock7Before = stockOf(7L);
        int stock11Before = stockOf(11L);
        HttpOutcome cancelConfirmed = exchange("PUT", "/api/orders/1002/status",
                Map.of("status", "CANCELLED"), employeeJwt, null);
        assertEquals(200, cancelConfirmed.status);
        assertEquals(2L, cancelConfirmed.body.get("confirmedBy").asLong());
        assertFalse(cancelConfirmed.body.get("confirmedAt").isNull());
        assertFalse(cancelConfirmed.body.get("cancelledAt").isNull());
        assertEquals(stock7Before + 1, stockOf(7L));
        assertEquals(stock11Before + 1, stockOf(11L));

        int stock13Before = stockOf(13L);
        int stock17Before = stockOf(17L);
        String employee3Jwt = tokenFor(3L, Role.EMPLOYEE);
        List<HttpOutcome> processingRace = runConcurrently(List.of(
                () -> exchange("PUT", "/api/orders/1003/status", Map.of("status", "CANCELLED"), employee3Jwt, null),
                () -> exchange("PUT", "/api/orders/1003/status", Map.of("status", "CANCELLED"), employee3Jwt, null)));
        long procSuccess = processingRace.stream().filter(o -> o.status == 200).count();
        long procConflict = processingRace.stream().filter(o -> o.status == 409 && "INVALID_ORDER_TRANSITION".equals(o.code)).count();
        assertEquals(1, procSuccess);
        assertEquals(1, procConflict);
        assertEquals(3L, db.queryForObject("SELECT confirmed_by FROM orders WHERE id = 1003", Long.class));
        assertNotNull(db.queryForObject("SELECT confirmed_at FROM orders WHERE id = 1003", java.sql.Timestamp.class));
        assertEquals(stock13Before + 2, stockOf(13L));
        assertEquals(stock17Before + 2, stockOf(17L));
    }

    @Test
    void c05_adminFoodInventoryContractAndCheckoutRace() throws Exception {
        String adminJwt = tokenFor(1L, Role.ADMIN);
        String customerJwt = tokenFor(4L, Role.CUSTOMER);

        // 1. ETag & version returned on GET
        HttpOutcome detail = exchange("GET", "/api/foods/1", null, null, null);
        assertEquals(200, detail.status);
        long initialVersion = detail.body.get("version").asLong();
        assertEquals("\"" + initialVersion + "\"", detail.etag);

        // 2. PUT with stockQuantity and missing precondition -> 428
        HttpOutcome missingPrecondition = exchange("PUT", "/api/foods/1", Map.of(
                "categoryId", 1, "name", "Phở bò tái", "price", 65000, "stockQuantity", 99, "status", "ACTIVE"),
                adminJwt, null);
        assertEquals(428, missingPrecondition.status);
        assertEquals("VERSION_PRECONDITION_REQUIRED", missingPrecondition.code);
        assertEquals(38, stockOf(1L));

        // 3. PUT with stale expectedVersion -> 409 CONCURRENCY_CONFLICT
        HttpOutcome staleUpdate = exchange("PUT", "/api/foods/1", Map.of(
                "categoryId", 1, "name", "Phở bò tái", "price", 65000, "stockQuantity", 99,
                "status", "ACTIVE", "expectedVersion", initialVersion + 5),
                adminJwt, null);
        assertEquals(409, staleUpdate.status);
        assertEquals("CONCURRENCY_CONFLICT", staleUpdate.code);
        assertEquals(38, stockOf(1L));

        // 4. PUT without stockQuantity still requires precondition (428) and preserves stock when precondition matches
        HttpOutcome missingMetaPrecondition = exchange("PUT", "/api/foods/1", Map.of(
                "categoryId", 1, "name", "Phở bò tái đặc biệt", "price", 66000, "status", "ACTIVE"),
                adminJwt, null);
        assertEquals(428, missingMetaPrecondition.status);
        assertEquals("VERSION_PRECONDITION_REQUIRED", missingMetaPrecondition.code);

        HttpOutcome metadataOnly = exchange("PUT", "/api/foods/1", Map.of(
                "categoryId", 1, "name", "Phở bò tái đặc biệt", "price", 66000, "status", "ACTIVE"),
                adminJwt, Map.of(HttpHeaders.IF_MATCH, "\"" + initialVersion + "\""));
        assertEquals(200, metadataOnly.status);
        assertEquals(38, stockOf(1L));
        assertEquals(initialVersion + 1, metadataOnly.body.get("version").asLong());
        assertEquals("\"" + (initialVersion + 1) + "\"", metadataOnly.etag);

        // 5. Stale Admin form vs Checkout (Admin reads version, customer buys 2 units, Admin PUTs old version -> 409)
        HttpOutcome adminLoaded = exchange("GET", "/api/foods/1", null, null, null);
        long loadedVersion = adminLoaded.body.get("version").asLong();
        HttpOutcome checkout = postOrder(customerJwt);
        assertEquals(201, checkout.status);
        assertEquals(36, stockOf(1L));

        HttpOutcome staleFormSave = exchange("PUT", "/api/foods/1", Map.of(
                "categoryId", 1, "name", "Phở bò tái đặc biệt", "price", 66000, "stockQuantity", 38,
                "status", "ACTIVE", "expectedVersion", loadedVersion),
                adminJwt, null);
        assertEquals(409, staleFormSave.status);
        assertEquals("CONCURRENCY_CONFLICT", staleFormSave.code);
        assertEquals(36, stockOf(1L));

        // 6. Admin refreshes version, updates via If-Match, and immediately chains another PUT using returned ETag
        HttpOutcome refreshed = exchange("GET", "/api/foods/1", null, null, null);
        long currentVersion = refreshed.body.get("version").asLong();
        HttpOutcome validHeaderUpdate = exchange("PUT", "/api/foods/1", Map.of(
                "categoryId", 1, "name", "Phở bò tái đặc biệt", "price", 66000, "stockQuantity", 100, "status", "ACTIVE"),
                adminJwt, Map.of(HttpHeaders.IF_MATCH, "\"" + currentVersion + "\""));
        assertEquals(200, validHeaderUpdate.status);
        assertEquals(100, stockOf(1L));
        assertEquals(currentVersion + 1, validHeaderUpdate.body.get("version").asLong());
        assertEquals("\"" + (currentVersion + 1) + "\"", validHeaderUpdate.etag);

        HttpOutcome chainedUpdate = exchange("PUT", "/api/foods/1", Map.of(
                "categoryId", 1, "name", "Phở bò tái đặc biệt", "price", 66000, "stockQuantity", 90, "status", "ACTIVE"),
                adminJwt, Map.of(HttpHeaders.IF_MATCH, validHeaderUpdate.etag));
        assertEquals(200, chainedUpdate.status);
        assertEquals(90, stockOf(1L));
        assertEquals(currentVersion + 2, chainedUpdate.body.get("version").asLong());
        assertEquals("\"" + (currentVersion + 2) + "\"", chainedUpdate.etag);

        // 7. Two-Admin concurrent PUT race on same version -> 1 wins (200), 1 rejected (409)
        long sharedVersion = chainedUpdate.body.get("version").asLong();
        List<HttpOutcome> twoAdminRace = runConcurrently(List.of(
                () -> exchange("PUT", "/api/foods/1", Map.of(
                        "categoryId", 1, "name", "Phở bò tái đặc biệt", "price", 66000,
                        "stockQuantity", 75, "status", "ACTIVE", "expectedVersion", sharedVersion), adminJwt, null),
                () -> exchange("PUT", "/api/foods/1", Map.of(
                        "categoryId", 1, "name", "Phở bò tái đặc biệt", "price", 66000,
                        "stockQuantity", 85, "status", "ACTIVE", "expectedVersion", sharedVersion), adminJwt, null)));
        long admin200 = twoAdminRace.stream().filter(o -> o.status == 200).count();
        long admin409 = twoAdminRace.stream().filter(o -> o.status == 409 && "CONCURRENCY_CONFLICT".equals(o.code)).count();
        assertEquals(1, admin200, "Two-admin race: " + twoAdminRace);
        assertEquals(1, admin409, "Two-admin race: " + twoAdminRace);
        int expectedWinnerStock = twoAdminRace.get(0).status == 200 ? 75 : 85;
        assertEquals(expectedWinnerStock, stockOf(1L));

        // 8. Concurrent race between Admin stock update and Customer checkout
        int adminConflicts = 0;
        int adminSuccesses = 0;
        for (int i = 0; i < 6; i++) {
            db.update("DELETE FROM cart_items WHERE cart_id = 1");
            cartService.addToCart(4L, new AddToCartRequest(1L, 1));
            HttpOutcome latest = exchange("GET", "/api/foods/1", null, null, null);
            long ver = latest.body.get("version").asLong();
            int baseStock = latest.body.get("stockQuantity").asInt();

            List<HttpOutcome> race = runConcurrently(List.of(
                    () -> exchange("PUT", "/api/foods/1", Map.of(
                            "categoryId", 1, "name", "Phở bò tái đặc biệt", "price", 66000,
                            "stockQuantity", baseStock + 10, "status", "ACTIVE", "expectedVersion", ver), adminJwt, null),
                    () -> postOrder(customerJwt)));
            HttpOutcome adminOut = race.get(0);
            HttpOutcome custOut = race.get(1);
            assertTrue(adminOut.status < 500 && custOut.status < 500);
            assertEquals(201, custOut.status);
            if (adminOut.status == 200) {
                adminSuccesses++;
                // Either admin ran first (baseStock + 10 - 1) or admin ran second would fail unless optimistic caught it
                assertEquals(baseStock + 9, stockOf(1L));
            } else {
                adminConflicts++;
                assertEquals(409, adminOut.status);
                assertEquals("CONCURRENCY_CONFLICT", adminOut.code);
                assertEquals(baseStock - 1, stockOf(1L));
            }
        }
        log.info("C05 Part C result: adminSuccesses={}, adminConflicts={}", adminSuccesses, adminConflicts);
    }

    @Test
    void c06_checkoutAndCartMutationAreStrictlySerialized() throws Exception {
        for (int trial = 0; trial < 5; trial++) {
            db.update("DELETE FROM cart_items WHERE cart_id = 1");
            cartService.addToCart(4L, new AddToCartRequest(1L, 1));
            int stock1Before = stockOf(1L);
            int stock3Before = stockOf(3L);
            int ordersBefore = countOrdersForUser(4L);

            List<Callable<String>> tasks = List.of(
                    () -> {
                        orderService.create(4L, new CreateOrderRequest(
                                OrderType.DINE_IN, "B01", null, null, null, PaymentMethod.CASH, null));
                        return "CHECKOUT_OK";
                    },
                    () -> {
                        cartService.addToCart(4L, new AddToCartRequest(3L, 2));
                        return "CART_ADD_OK";
                    });

            List<String> results = runConcurrently(tasks);
            assertEquals(List.of("CHECKOUT_OK", "CART_ADD_OK"), results);
            assertEquals(ordersBefore + 1, countOrdersForUser(4L));

            int stock1After = stockOf(1L);
            int stock3After = stockOf(3L);
            int cartQty3 = db.queryForObject(
                    "SELECT COALESCE(SUM(ci.quantity), 0) FROM cart_items ci JOIN carts c ON c.id = ci.cart_id WHERE c.user_id = 4 AND ci.food_id = 3",
                    Integer.class);
            int orderedQty3 = stock3Before - stock3After;
            assertEquals(stock1Before - 1, stock1After);
            assertEquals(2, orderedQty3 + cartQty3,
                    "Total food 3 across order + cart must equal 2; ordered=" + orderedQty3 + ", cart=" + cartQty3);
        }
    }

    @Test
    void c07_reverseOrderMultiFoodCheckoutsNeverDeadlockAndConserveStock() throws Exception {
        for (int round = 0; round < 5; round++) {
            db.update("UPDATE foods SET stock_quantity = 5, status = 'ACTIVE' WHERE id IN (1, 2)");
            List<Long> customerIds = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                long uid = 201L + round * 10L + i;
                insertCustomer(uid);
                if (i % 2 == 0) {
                    cartService.addToCart(uid, new AddToCartRequest(1L, 1));
                    cartService.addToCart(uid, new AddToCartRequest(2L, 1));
                } else {
                    cartService.addToCart(uid, new AddToCartRequest(2L, 1));
                    cartService.addToCart(uid, new AddToCartRequest(1L, 1));
                }
                customerIds.add(uid);
            }

            List<Callable<HttpOutcome>> tasks = new ArrayList<>();
            for (long uid : customerIds) {
                String jwt = tokenFor(uid, Role.CUSTOMER);
                tasks.add(() -> postOrder(jwt));
            }
            List<HttpOutcome> outcomes = runConcurrently(tasks);
            long created = outcomes.stream().filter(o -> o.status == 201).count();
            long insufficient = outcomes.stream().filter(o -> o.status == 409 && "INSUFFICIENT_STOCK".equals(o.code)).count();
            long serverErrors = outcomes.stream().filter(o -> o.status >= 500).count();

            log.info("C07 round {}: created201={}, insufficient409={}, server5xx={}, stock1={}, stock2={}",
                    round + 1, created, insufficient, serverErrors, stockOf(1L), stockOf(2L));

            assertEquals(0, serverErrors, "Deadlock or 500 occurred: " + outcomes);
            assertEquals(5, created);
            assertEquals(3, insufficient);
            assertEquals(0, stockOf(1L));
            assertEquals(0, stockOf(2L));
        }

        // Verify OrderDto.items preserves cart insertion order [2, 1] even though stock reserved in [1, 2]
        long verifyUid = 299L;
        insertCustomer(verifyUid);
        cartService.addToCart(verifyUid, new AddToCartRequest(2L, 1));
        cartService.addToCart(verifyUid, new AddToCartRequest(1L, 1));
        db.update("UPDATE foods SET stock_quantity = 5 WHERE id IN (1, 2)");
        OrderDto dto = orderService.create(verifyUid, new CreateOrderRequest(
                OrderType.DINE_IN, "B09", null, null, null, PaymentMethod.CASH, null));
        assertEquals(List.of(2L, 1L), dto.items().stream().map(i -> i.foodId()).toList());
    }

    @Test
    void c08_multiFoodAtomicRollbackWhenSecondFoodInsufficientOrInactive() {
        db.update("UPDATE foods SET stock_quantity = 10, status = 'ACTIVE' WHERE id = 1");
        db.update("UPDATE foods SET stock_quantity = 1, status = 'ACTIVE' WHERE id = 14");
        int ordersBefore = countOrders();
        int cartItemsBefore = countCartItemsForUser(4L);

        BusinessException insufficient = assertThrows(BusinessException.class, () -> orderService.create(
                4L, new CreateOrderRequest(OrderType.DINE_IN, "B05", null, null, null, PaymentMethod.CASH, null)));
        assertEquals("INSUFFICIENT_STOCK", insufficient.code());
        assertEquals(10, stockOf(1L));
        assertEquals(1, stockOf(14L));
        assertEquals(ordersBefore, countOrders());
        assertEquals(cartItemsBefore, countCartItemsForUser(4L));

        db.update("UPDATE foods SET stock_quantity = 10, status = 'INACTIVE' WHERE id = 14");
        BusinessException unavailable = assertThrows(BusinessException.class, () -> orderService.create(
                4L, new CreateOrderRequest(OrderType.DINE_IN, "B05", null, null, null, PaymentMethod.CASH, null)));
        assertEquals("FOOD_UNAVAILABLE", unavailable.code());
        assertEquals(10, stockOf(1L));
        assertEquals(ordersBefore, countOrders());
        assertEquals(cartItemsBefore, countCartItemsForUser(4L));
    }

    @Test
    void c09_checkoutRetryAfterCommitReturnsEmptyCartAndDoesNotDuplicateOrder() throws Exception {
        String jwt = tokenFor(4L, Role.CUSTOMER);
        int ordersBefore = countOrdersForUser(4L);
        int stock1Before = stockOf(1L);

        HttpOutcome first = postOrder(jwt);
        assertEquals(201, first.status);
        HttpOutcome retry = postOrder(jwt);
        assertEquals(400, retry.status);
        assertEquals("EMPTY_CART", retry.code);

        assertEquals(ordersBefore + 1, countOrdersForUser(4L));
        assertEquals(stock1Before - 2, stockOf(1L));
    }

    @Test
    void c10_concurrentCartIncrementsAndFirstCartCreationRace() throws Exception {
        // Part A: 10 concurrent +1 increments on existing cart item (seed user 4 has food 1 qty 2)
        final int incrementThreads = 10;
        String customer4Jwt = tokenFor(4L, Role.CUSTOMER);
        List<Callable<HttpOutcome>> incrementTasks = new ArrayList<>();
        for (int i = 0; i < incrementThreads; i++) {
            incrementTasks.add(() -> exchange("POST", "/api/cart/items",
                    Map.of("foodId", 1, "quantity", 1), customer4Jwt, null));
        }
        List<HttpOutcome> incrementOutcomes = runConcurrently(incrementTasks);
        long incrementOk = incrementOutcomes.stream().filter(o -> o.status == 200).count();
        long incrementErrors = incrementOutcomes.stream().filter(o -> o.status != 200).count();
        int qtyAfter = db.queryForObject(
                "SELECT quantity FROM cart_items WHERE cart_id = 1 AND food_id = 1", Integer.class);
        log.info("C10 Part A result: threads={}, ok200={}, errors={}, finalQty={}",
                incrementThreads, incrementOk, incrementErrors, qtyAfter);
        assertEquals(incrementThreads, incrementOk);
        assertEquals(0, incrementErrors);
        assertEquals(2 + incrementThreads, qtyAfter);

        // Part B: 8 concurrent addToCart calls for user 6 with NO existing cart row
        db.update("DELETE FROM carts WHERE user_id = 6");
        final int firstCartThreads = 8;
        String customer6Jwt = tokenFor(6L, Role.CUSTOMER);
        List<Callable<HttpOutcome>> firstCartTasks = new ArrayList<>();
        for (int i = 0; i < firstCartThreads; i++) {
            firstCartTasks.add(() -> exchange("POST", "/api/cart/items",
                    Map.of("foodId", 5, "quantity", 1), customer6Jwt, null));
        }
        List<HttpOutcome> firstCartOutcomes = runConcurrently(firstCartTasks);
        long firstCartOk = firstCartOutcomes.stream().filter(o -> o.status == 200).count();
        long firstCartErrors = firstCartOutcomes.stream().filter(o -> o.status != 200).count();
        int cartRows = db.queryForObject("SELECT COUNT(*) FROM carts WHERE user_id = 6", Integer.class);
        int user6Qty = db.queryForObject(
                "SELECT ci.quantity FROM cart_items ci JOIN carts c ON c.id = ci.cart_id WHERE c.user_id = 6 AND ci.food_id = 5",
                Integer.class);
        log.info("C10 Part B (First-Cart Race): threads={}, ok200={}, errors={}, cartRows={}, finalQty={}",
                firstCartThreads, firstCartOk, firstCartErrors, cartRows, user6Qty);
        assertEquals(firstCartThreads, firstCartOk);
        assertEquals(0, firstCartErrors);
        assertEquals(1, cartRows);
        assertEquals(firstCartThreads, user6Qty);
    }

    @Test
    void c11_concurrentAdminDeactivateVsCustomerCheckoutNeverReturns500OrFalseInsufficientStock() throws Exception {
        String adminJwt = tokenFor(1L, Role.ADMIN);
        for (int trial = 0; trial < 6; trial++) {
            db.update("UPDATE foods SET stock_quantity = 20, status = 'ACTIVE' WHERE id = 1");
            long uid = 301L + trial;
            insertCustomer(uid);
            cartService.addToCart(uid, new AddToCartRequest(1L, 1));
            String customerJwt = tokenFor(uid, Role.CUSTOMER);

            List<HttpOutcome> outcomes = runConcurrently(List.of(
                    () -> exchange("DELETE", "/api/foods/1", null, adminJwt, null),
                    () -> postOrder(customerJwt)));
            HttpOutcome adminDelete = outcomes.get(0);
            HttpOutcome custCheckout = outcomes.get(1);

            assertEquals(204, adminDelete.status, "Admin DELETE must not hit spurious 409 or 500: " + adminDelete);
            assertTrue(custCheckout.status == 201 || (custCheckout.status == 409 && "FOOD_UNAVAILABLE".equals(custCheckout.code)),
                    "Customer checkout must either commit (201) or report FOOD_UNAVAILABLE (409), never INSUFFICIENT_STOCK or 500: " + custCheckout);
            assertEquals(custCheckout.status == 201 ? 19 : 20, stockOf(1L));
            assertEquals("INACTIVE", db.queryForObject("SELECT status FROM foods WHERE id = 1", String.class));
        }
    }

    @Test
    void c12_adminReadsInactiveFoodAndReactivatesWhilePublicAndCustomerStayBlocked() throws Exception {
        String adminJwt = tokenFor(1L, Role.ADMIN);
        String customerJwt = tokenFor(4L, Role.CUSTOMER);
        String employeeJwt = tokenFor(2L, Role.EMPLOYEE);

        HttpOutcome deactivated = exchange("DELETE", "/api/foods/1", null, adminJwt, null);
        assertEquals(204, deactivated.status);
        long inactiveVersion = versionOfFood(1L);
        assertEquals("\"" + inactiveVersion + "\"", deactivated.etag, "DELETE phải trả ETag mới");

        // Public, Customer và Employee không nhìn thấy món INACTIVE
        assertEquals(404, exchange("GET", "/api/foods/1", null, null, null).status);
        assertEquals(404, exchange("GET", "/api/foods/1", null, customerJwt, null).status);
        assertEquals(404, exchange("GET", "/api/foods/1", null, employeeJwt, null).status);

        HttpOutcome publicList = exchange("GET", "/api/foods", null, null, null);
        assertEquals(200, publicList.status);
        for (JsonNode item : publicList.body) {
            assertNotEquals(1L, item.get("id").asLong());
        }
        HttpOutcome publicSearch = exchange("GET", "/api/foods/search?q=Ph%E1%BB%9F", null, null, null);
        assertEquals(200, publicSearch.status);
        for (JsonNode item : publicSearch.body) {
            assertNotEquals(1L, item.get("id").asLong());
        }

        // Admin đọc được món INACTIVE cùng version và ETag chính xác
        HttpOutcome adminRead = exchange("GET", "/api/foods/1", null, adminJwt, null);
        assertEquals(200, adminRead.status, "Admin phải đọc được món INACTIVE");
        assertEquals("INACTIVE", adminRead.body.get("status").asText());
        assertEquals(inactiveVersion, adminRead.body.get("version").asLong());
        assertEquals("\"" + inactiveVersion + "\"", adminRead.etag);

        // Stale version khi mở bán lại bị từ chối 409
        HttpOutcome staleReactivate = exchange("PUT", "/api/foods/1", Map.of(
                "categoryId", 1, "name", "Phở bò tái", "price", 65000,
                "stockQuantity", 50, "status", "ACTIVE"),
                adminJwt, Map.of(HttpHeaders.IF_MATCH, "\"0\""));
        assertEquals(409, staleReactivate.status);
        assertEquals("CONCURRENCY_CONFLICT", staleReactivate.code);
        assertEquals("INACTIVE", db.queryForObject("SELECT status FROM foods WHERE id = 1", String.class));

        // Admin nhập kho và kích hoạt bán lại bằng ETag mới nhất
        HttpOutcome reactivated = exchange("PUT", "/api/foods/1", Map.of(
                "categoryId", 1, "name", "Phở bò tái", "price", 65000,
                "stockQuantity", 50, "status", "ACTIVE"),
                adminJwt, Map.of(HttpHeaders.IF_MATCH, adminRead.etag));
        assertEquals(200, reactivated.status);
        assertEquals("ACTIVE", reactivated.body.get("status").asText());
        assertEquals(50, reactivated.body.get("stockQuantity").asInt());
        assertEquals(inactiveVersion + 1, reactivated.body.get("version").asLong());
        assertEquals("\"" + (inactiveVersion + 1) + "\"", reactivated.etag);

        // Sau khi kích hoạt lại, public đọc được và customer checkout bình thường
        assertEquals(200, exchange("GET", "/api/foods/1", null, null, null).status);
        HttpOutcome checkout = postOrder(customerJwt);
        assertEquals(201, checkout.status);
    }

    @Test
    void c13_staleMetadataUpdatesAndDeleteVsPutNeverOverwriteNewerState() throws Exception {
        String adminJwt = tokenFor(1L, Role.ADMIN);

        // 1. Admin A mở form ở version v0; Admin B cập nhật giá (metadata-only) -> v0 + 1; Admin A gửi form cũ phải bị 409/428
        HttpOutcome initial = exchange("GET", "/api/foods/1", null, adminJwt, null);
        long v0 = initial.body.get("version").asLong();

        HttpOutcome metadataNoVersion = exchange("PUT", "/api/foods/1", Map.of(
                "categoryId", 1, "name", "Phở bò tái cũ", "price", 65000, "status", "ACTIVE"),
                adminJwt, null);
        assertEquals(428, metadataNoVersion.status, "PUT metadata thiếu version phải bị từ chối 428");
        assertEquals("VERSION_PRECONDITION_REQUIRED", metadataNoVersion.code);

        HttpOutcome adminBUpdate = exchange("PUT", "/api/foods/1", Map.of(
                "categoryId", 1, "name", "Phở bò tái B", "price", 72000, "status", "ACTIVE"),
                adminJwt, Map.of(HttpHeaders.IF_MATCH, "\"" + v0 + "\""));
        assertEquals(200, adminBUpdate.status);
        long v1 = adminBUpdate.body.get("version").asLong();
        assertEquals(v0 + 1, v1);

        HttpOutcome staleAdminAPut = exchange("PUT", "/api/foods/1", Map.of(
                "categoryId", 1, "name", "Phở bò tái A", "price", 60000, "status", "ACTIVE"),
                adminJwt, Map.of(HttpHeaders.IF_MATCH, "\"" + v0 + "\""));
        assertEquals(409, staleAdminAPut.status);
        assertEquals("CONCURRENCY_CONFLICT", staleAdminAPut.code);
        assertEquals("Phở bò tái B", db.queryForObject("SELECT name FROM foods WHERE id = 1", String.class));

        // 2. Hai Admin cùng cập nhật metadata đồng thời với cùng ETag -> 1 thành công, 1 409
        List<HttpOutcome> metadataRace = runConcurrently(List.of(
                () -> exchange("PUT", "/api/foods/1", Map.of(
                        "categoryId", 1, "name", "Phở Admin 1", "price", 73000, "status", "ACTIVE"),
                        adminJwt, Map.of(HttpHeaders.IF_MATCH, "\"" + v1 + "\"")),
                () -> exchange("PUT", "/api/foods/1", Map.of(
                        "categoryId", 1, "name", "Phở Admin 2", "price", 74000, "status", "ACTIVE"),
                        adminJwt, Map.of(HttpHeaders.IF_MATCH, "\"" + v1 + "\""))));
        assertEquals(1, metadataRace.stream().filter(o -> o.status == 200).count(), "Metadata race: " + metadataRace);
        assertEquals(1, metadataRace.stream().filter(o -> o.status == 409 && "CONCURRENCY_CONFLICT".equals(o.code)).count(),
                "Metadata race: " + metadataRace);

        // 3. Đồng thời metadata PUT và stock PUT -> 1 thành công, 1 409
        long v2 = versionOfFood(1L);
        List<HttpOutcome> metaVsStockRace = runConcurrently(List.of(
                () -> exchange("PUT", "/api/foods/1", Map.of(
                        "categoryId", 1, "name", "Phở đổi tên", "price", 75000),
                        adminJwt, Map.of(HttpHeaders.IF_MATCH, "\"" + v2 + "\"")),
                () -> exchange("PUT", "/api/foods/1", Map.of(
                        "categoryId", 1, "name", "Phở đổi kho", "price", 76000, "stockQuantity", 90),
                        adminJwt, Map.of(HttpHeaders.IF_MATCH, "\"" + v2 + "\""))));
        assertEquals(1, metaVsStockRace.stream().filter(o -> o.status == 200).count(), "Meta vs stock: " + metaVsStockRace);
        assertEquals(1, metaVsStockRace.stream().filter(o -> o.status == 409 && "CONCURRENCY_CONFLICT".equals(o.code)).count(),
                "Meta vs stock: " + metaVsStockRace);

        // 4. DELETE trước khi stale PUT tới -> PUT cũ không thể phục sinh món đã DELETE
        long beforeDeleteVersion = versionOfFood(1L);
        HttpOutcome deleted = exchange("DELETE", "/api/foods/1", null, adminJwt,
                Map.of(HttpHeaders.IF_MATCH, "\"" + beforeDeleteVersion + "\""));
        assertEquals(204, deleted.status);
        HttpOutcome resurrectAttempt = exchange("PUT", "/api/foods/1", Map.of(
                "categoryId", 1, "name", "Phở phục sinh", "price", 65000, "status", "ACTIVE"),
                adminJwt, Map.of(HttpHeaders.IF_MATCH, "\"" + beforeDeleteVersion + "\""));
        assertEquals(409, resurrectAttempt.status);
        assertEquals("INACTIVE", db.queryForObject("SELECT status FROM foods WHERE id = 1", String.class));

        // 5. DELETE đồng thời với PUT dùng chung version
        for (int trial = 0; trial < 4; trial++) {
            final int raceTrial = trial;
            db.update("UPDATE foods SET status = 'ACTIVE', stock_quantity = 40 WHERE id = 1");
            long sharedVer = versionOfFood(1L);
            List<HttpOutcome> deleteVsPut = runConcurrently(List.of(
                    () -> exchange("DELETE", "/api/foods/1", null, adminJwt,
                            Map.of(HttpHeaders.IF_MATCH, "\"" + sharedVer + "\"")),
                    () -> exchange("PUT", "/api/foods/1", Map.of(
                            "categoryId", 1, "name", "Phở race " + raceTrial, "price", 68000, "status", "ACTIVE"),
                            adminJwt, Map.of(HttpHeaders.IF_MATCH, "\"" + sharedVer + "\""))));
            HttpOutcome delOut = deleteVsPut.get(0);
            HttpOutcome putOut = deleteVsPut.get(1);
            assertTrue((delOut.status == 204 && putOut.status == 409)
                    || (putOut.status == 200 && delOut.status == 409),
                    "DELETE vs PUT with shared If-Match must allow exactly one winner: " + deleteVsPut);
            assertEquals(delOut.status == 204 ? "INACTIVE" : "ACTIVE",
                    db.queryForObject("SELECT status FROM foods WHERE id = 1", String.class));
        }
    }

    private void insertCustomer(long id) {
        String phone = String.format("09%08d", id);
        db.update("""
                INSERT INTO users (id, full_name, email, phone, password_hash, role, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'CUSTOMER', 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """,
                id, "Customer " + id, "customer" + id + "@concurrency.test", phone, DUMMY_BCRYPT);
    }

    private String tokenFor(long userId, Role role) {
        return tokenIssuer.issue(new AuthenticatedUser(String.valueOf(userId), role)).value();
    }

    private HttpOutcome postOrder(String jwt) throws Exception {
        return exchange("POST", "/api/orders",
                Map.of("orderType", "DINE_IN", "tableNumber", "B05", "paymentMethod", "CASH"),
                jwt, null);
    }

    private HttpOutcome exchange(String method, String path, Object body, String jwt, Map<String, String> extraHeaders)
            throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (jwt != null) {
            headers.setBearerAuth(jwt);
        }
        if (extraHeaders != null) {
            extraHeaders.forEach(headers::add);
        }
        String payload = body != null ? json.writeValueAsString(body) : null;
        ResponseEntity<String> response = rest.exchange(
                path, HttpMethod.valueOf(method), new HttpEntity<>(payload, headers), String.class);
        JsonNode parsed = response.getBody() != null && !response.getBody().isBlank()
                ? json.readTree(response.getBody()) : null;
        String code = parsed != null && parsed.hasNonNull("code") ? parsed.get("code").asText() : null;
        String etag = response.getHeaders().getETag();
        return new HttpOutcome(response.getStatusCode().value(), code, etag, parsed);
    }

    private <T> List<T> runConcurrently(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>(tasks.size());
            for (Callable<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(15, TimeUnit.SECONDS), "Barrier timeout waiting for threads");
                    return task.call();
                }));
            }
            assertTrue(ready.await(15, TimeUnit.SECONDS), "Threads did not become ready in time");
            start.countDown();
            List<T> results = new ArrayList<>(tasks.size());
            for (Future<T> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    private int stockOf(long foodId) {
        return db.queryForObject("SELECT stock_quantity FROM foods WHERE id = ?", Integer.class, foodId);
    }

    private long versionOfFood(long foodId) {
        return db.queryForObject("SELECT version FROM foods WHERE id = ?", Long.class, foodId);
    }

    private int countOrders() {
        return db.queryForObject("SELECT COUNT(*) FROM orders", Integer.class);
    }

    private int countOrdersForUser(long userId) {
        return db.queryForObject("SELECT COUNT(*) FROM orders WHERE user_id = ?", Integer.class, userId);
    }

    private int countCartItemsForUser(long userId) {
        return db.queryForObject(
                "SELECT COUNT(*) FROM cart_items ci JOIN carts c ON c.id = ci.cart_id WHERE c.user_id = ?",
                Integer.class, userId);
    }

    private record HttpOutcome(int status, String code, String etag, JsonNode body) {}
}
