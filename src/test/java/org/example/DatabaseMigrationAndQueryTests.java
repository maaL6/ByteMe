package org.example;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.example.dto.OrderPage;
import org.example.entity.Cart;
import org.example.entity.Food;
import org.example.entity.Order;
import org.example.entity.OrderStatus;
import org.example.entity.OrderType;
import org.example.entity.User;
import org.example.platform.config.Phase1BaselineValidator;
import org.example.repository.CartRepository;
import org.example.repository.FoodRepository;
import org.example.repository.OrderRepository;
import org.example.repository.UserRepository;
import org.example.service.OrderService;
import org.example.shared.api.Role;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.jpa.hibernate.generate_statistics=true"
})
@ActiveProfiles("test")
@Testcontainers
class DatabaseMigrationAndQueryTests {

    @Container
    static final MySQLContainer<?> FRESH_MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("byteme_fresh_migration");

    @Container
    static final MySQLContainer<?> PHASE1_MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("byteme_phase1_upgrade")
            .withInitScript("db/schema.sql");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", FRESH_MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", FRESH_MYSQL::getUsername);
        properties.add("spring.datasource.password", FRESH_MYSQL::getPassword);
        TestAuthKeys.register(properties);
    }

    @Autowired
    JdbcTemplate db;
    @Autowired
    EntityManagerFactory emf;
    @Autowired
    EntityManager entityManager;
    @Autowired
    TransactionTemplate transactions;
    @Autowired
    OrderService orderService;
    @Autowired
    OrderRepository orderRepository;
    @Autowired
    FoodRepository foodRepository;
    @Autowired
    UserRepository userRepository;
    @Autowired
    CartRepository cartRepository;

    @BeforeEach
    void reseedFreshDatabase() {
        for (String table : List.of("order_items", "orders", "cart_items", "carts", "foods", "categories", "users")) {
            db.update("DELETE FROM " + table);
        }
        new ResourceDatabasePopulator(new ClassPathResource("db/seed.sql"))
                .execute(Objects.requireNonNull(db.getDataSource()));
    }

    @Test
    void freshDbRunsV1AndV2MigrationsAndEnforcesAllCheckConstraints() {
        List<Map<String, Object>> history = db.queryForList(
                "SELECT version, description, type, success FROM flyway_schema_history ORDER BY installed_rank");
        assertEquals(2, history.size());
        assertEquals("1", history.get(0).get("version"));
        assertEquals(Boolean.TRUE, toBoolean(history.get(0).get("success")));
        assertEquals("2", history.get(1).get("version"));
        assertEquals(Boolean.TRUE, toBoolean(history.get(1).get("success")));

        for (String table : List.of("foods", "orders", "cart_items")) {
            Map<String, Object> col = db.queryForMap("""
                    SELECT DATA_TYPE, IS_NULLABLE, COLUMN_DEFAULT
                    FROM information_schema.COLUMNS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = 'version'
                    """, table);
            assertEquals("bigint", col.get("DATA_TYPE").toString().toLowerCase());
            assertEquals("NO", col.get("IS_NULLABLE"));
            assertEquals("0", col.get("COLUMN_DEFAULT").toString());
        }

        Set<String> foodIndexes = Set.copyOf(db.queryForList("""
                SELECT DISTINCT INDEX_NAME FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'foods'
                """, String.class));
        assertTrue(foodIndexes.contains("idx_foods_status_cat_id"));

        Set<String> orderIndexes = Set.copyOf(db.queryForList("""
                SELECT DISTINCT INDEX_NAME FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'orders'
                """, String.class));
        assertTrue(orderIndexes.contains("idx_orders_user_status_created"));
        assertTrue(orderIndexes.contains("idx_orders_status_type_created"));

        Set<String> orderItemIndexes = Set.copyOf(db.queryForList("""
                SELECT DISTINCT INDEX_NAME FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'order_items'
                """, String.class));
        assertTrue(orderItemIndexes.contains("uq_order_items_order_food"));
        assertFalse(orderItemIndexes.contains("idx_order_items_order_id"));

        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            rejectCheck(db, "chk_foods_stock_quantity", "UPDATE foods SET stock_quantity = -1 WHERE id = 1");
            rejectCheck(db, "chk_foods_price", "UPDATE foods SET price = 0.00 WHERE id = 1");
            rejectCheck(db, "chk_foods_price", "UPDATE foods SET price = -500.00 WHERE id = 1");
            rejectCheck(db, "chk_cart_items_quantity", "UPDATE cart_items SET quantity = 0 WHERE id = 1");
            rejectCheck(db, "chk_cart_items_quantity", "INSERT INTO cart_items (cart_id, food_id, quantity) VALUES (3, 1, -2)");
            rejectCheck(db, "chk_order_items_quantity", "UPDATE order_items SET quantity = 0 WHERE id = 1");
            rejectCheck(db, "chk_order_items_quantity", "UPDATE order_items SET quantity = -1 WHERE id = 1");
            rejectCheck(db, "chk_order_items_unit_price", "UPDATE order_items SET unit_price = -0.01 WHERE id = 1");
            assertEquals(1, db.update("UPDATE order_items SET unit_price = 0.00 WHERE id = 1"));
        });
    }

    @Test
    void existingPhase1DbUpgradesViaFlywayBaselineAndPreservesSeedDataAndTotals() {
        var phase1Ds = new DriverManagerDataSource(
                PHASE1_MYSQL.getJdbcUrl(), PHASE1_MYSQL.getUsername(), PHASE1_MYSQL.getPassword());
        var phase1Db = new JdbcTemplate(phase1Ds);
        new ResourceDatabasePopulator(new ClassPathResource("db/seed.sql")).execute(phase1Ds);

        Integer versionColsBefore = phase1Db.queryForObject("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND COLUMN_NAME = 'version'
                  AND TABLE_NAME IN ('foods', 'orders', 'cart_items')
                """, Integer.class);
        assertEquals(0, versionColsBefore);

        Flyway.configure()
                .dataSource(phase1Ds)
                .locations("classpath:db/migration")
                .baselineOnMigrate(true)
                .baselineVersion("1")
                .validateOnMigrate(true)
                .callbacks(new Phase1BaselineValidator())
                .load()
                .migrate();

        List<Map<String, Object>> history = phase1Db.queryForList(
                "SELECT version, type, success FROM flyway_schema_history ORDER BY installed_rank");
        assertEquals(2, history.size());
        assertEquals("1", history.get(0).get("version"));
        assertEquals("BASELINE", history.get(0).get("type"));
        assertEquals(Boolean.TRUE, toBoolean(history.get(0).get("success")));
        assertEquals("2", history.get(1).get("version"));
        assertEquals("SQL", history.get(1).get("type"));
        assertEquals(Boolean.TRUE, toBoolean(history.get(1).get("success")));

        Map<String, Long> expectedCounts = Map.of(
                "users", 8L, "categories", 6L, "foods", 18L, "carts", 5L,
                "cart_items", 6L, "orders", 8L, "order_items", 16L);
        expectedCounts.forEach((table, count) -> assertEquals(count,
                phase1Db.queryForObject("SELECT COUNT(*) FROM " + table, Long.class), table));

        Map<Long, BigDecimal> expectedTotals = Map.of(
                1001L, new BigDecimal("180000.00"), 1002L, new BigDecimal("77000.00"),
                1003L, new BigDecimal("126000.00"), 1004L, new BigDecimal("130000.00"),
                1005L, new BigDecimal("152000.00"), 1006L, new BigDecimal("90000.00"),
                1007L, new BigDecimal("110000.00"), 1008L, new BigDecimal("125000.00"));
        expectedTotals.forEach((orderId, expected) -> {
            BigDecimal actual = phase1Db.queryForObject(
                    "SELECT COALESCE(SUM(unit_price * quantity), 0) FROM order_items WHERE order_id = ?",
                    BigDecimal.class, orderId);
            assertEquals(0, expected.compareTo(actual), "Order total mismatch for " + orderId);
        });

        assertEquals(0, phase1Db.queryForObject("SELECT COUNT(*) FROM foods WHERE version <> 0", Integer.class));
        assertEquals(0, phase1Db.queryForObject("SELECT COUNT(*) FROM orders WHERE version <> 0", Integer.class));
        assertEquals(0, phase1Db.queryForObject("SELECT COUNT(*) FROM cart_items WHERE version <> 0", Integer.class));

        rejectCheck(phase1Db, "chk_foods_stock_quantity", "UPDATE foods SET stock_quantity = -1 WHERE id = 1");
    }

    @Test
    void flywayBaselineGuardRejectsForeignIncompleteOrDirtySchemasWithoutPartialMutation() {
        String baseUrl = FRESH_MYSQL.getJdbcUrl().replace("/byteme_fresh_migration", "/mysql");
        var rootAdminDs = new DriverManagerDataSource(baseUrl, "root", FRESH_MYSQL.getPassword());
        var rootDb = new JdbcTemplate(rootAdminDs);
        List<String> tempSchemas = List.of("wrong_schema_test", "incomplete_schema_test", "dirty_phase1_test");
        try {
            for (String schema : tempSchemas) {
                rootDb.execute("DROP DATABASE IF EXISTS `" + schema + "`");
                rootDb.execute("CREATE DATABASE `" + schema + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_ci");
            }

            var wrongDs = new DriverManagerDataSource(baseUrl.replace("/mysql", "/wrong_schema_test"), "root", FRESH_MYSQL.getPassword());
            new JdbcTemplate(wrongDs).execute("CREATE TABLE unrelated_items (id BIGINT PRIMARY KEY)");
            assertThrows(FlywayException.class, () -> Flyway.configure()
                    .dataSource(wrongDs)
                    .locations("classpath:db/migration")
                    .baselineOnMigrate(true)
                    .baselineVersion("1")
                    .callbacks(new Phase1BaselineValidator())
                    .load()
                    .migrate());
            assertEquals(0, rootDb.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = 'wrong_schema_test' AND TABLE_NAME = 'flyway_schema_history'
                    """, Integer.class));

            var incompleteDs = new DriverManagerDataSource(baseUrl.replace("/mysql", "/incomplete_schema_test"), "root", FRESH_MYSQL.getPassword());
            new JdbcTemplate(incompleteDs).execute("CREATE TABLE users (id BIGINT PRIMARY KEY)");
            assertThrows(FlywayException.class, () -> Flyway.configure()
                    .dataSource(incompleteDs)
                    .locations("classpath:db/migration")
                    .baselineOnMigrate(true)
                    .baselineVersion("1")
                    .callbacks(new Phase1BaselineValidator())
                    .load()
                    .migrate());
            assertEquals(0, rootDb.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = 'incomplete_schema_test' AND TABLE_NAME = 'flyway_schema_history'
                    """, Integer.class));

            var dirtyDs = new DriverManagerDataSource(baseUrl.replace("/mysql", "/dirty_phase1_test"), "root", FRESH_MYSQL.getPassword());
            new ResourceDatabasePopulator(new ClassPathResource("db/schema.sql"), new ClassPathResource("db/seed.sql"))
                    .execute(dirtyDs);
            new JdbcTemplate(dirtyDs).update("UPDATE foods SET stock_quantity = -3 WHERE id = 1");
            assertThrows(FlywayException.class, () -> Flyway.configure()
                    .dataSource(dirtyDs)
                    .locations("classpath:db/migration")
                    .baselineOnMigrate(true)
                    .baselineVersion("1")
                    .callbacks(new Phase1BaselineValidator())
                    .load()
                    .migrate());
            assertEquals(0, rootDb.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = 'dirty_phase1_test' AND TABLE_NAME = 'flyway_schema_history'
                    """, Integer.class));
            assertEquals(0, rootDb.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.COLUMNS
                    WHERE TABLE_SCHEMA = 'dirty_phase1_test' AND TABLE_NAME = 'foods' AND COLUMN_NAME = 'version'
                    """, Integer.class));
        } finally {
            for (String schema : tempSchemas) {
                rootDb.execute("DROP DATABASE IF EXISTS `" + schema + "`");
            }
        }
    }

    @Test
    void u2ManualRollbackRestoresFkIndexPreservesDataAndAllowsCleanV2Remigration() throws Exception {
        String baseUrl = FRESH_MYSQL.getJdbcUrl().replace("/byteme_fresh_migration", "/mysql");
        var rootDb = new JdbcTemplate(new DriverManagerDataSource(baseUrl, "root", FRESH_MYSQL.getPassword()));
        String schema = "u2_rollback_test";
        try {
            rootDb.execute("DROP DATABASE IF EXISTS `" + schema + "`");
            rootDb.execute("CREATE DATABASE `" + schema + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_ci");
            var testDs = new DriverManagerDataSource(baseUrl.replace("/mysql", "/" + schema), "root", FRESH_MYSQL.getPassword());
            var testDb = new JdbcTemplate(testDs);

            // 1. Apply V1 only and confirm implicit fk_orders_user index exists
            Flyway.configure()
                    .dataSource(testDs)
                    .locations("classpath:db/migration")
                    .target("1")
                    .load()
                    .migrate();
            List<String> v1OrderIndexes = testDb.queryForList("""
                    SELECT DISTINCT INDEX_NAME FROM information_schema.STATISTICS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'orders'
                    """, String.class);
            assertTrue(v1OrderIndexes.contains("fk_orders_user"), "V1 orders indexes: " + v1OrderIndexes);

            // 2. Apply V2 and confirm InnoDB replaced fk_orders_user with idx_orders_user_status_created
            Flyway.configure()
                    .dataSource(testDs)
                    .locations("classpath:db/migration")
                    .validateOnMigrate(true)
                    .callbacks(new Phase1BaselineValidator())
                    .load()
                    .migrate();
            List<String> v2OrderIndexes = testDb.queryForList("""
                    SELECT DISTINCT INDEX_NAME FROM information_schema.STATISTICS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'orders'
                    """, String.class);
            assertTrue(v2OrderIndexes.contains("idx_orders_user_status_created"));
            assertFalse(v2OrderIndexes.contains("fk_orders_user"),
                    "InnoDB drops implicit fk_orders_user once composite index on (user_id, ...) is created: " + v2OrderIndexes);

            // 3. Seed baseline data and verify totals before rollback
            new ResourceDatabasePopulator(new ClassPathResource("db/seed.sql")).execute(testDs);
            Map<String, Long> expectedCounts = Map.of(
                    "users", 8L, "categories", 6L, "foods", 18L, "carts", 5L,
                    "cart_items", 6L, "orders", 8L, "order_items", 16L);
            Map<Long, BigDecimal> expectedTotals = Map.of(
                    1001L, new BigDecimal("180000.00"), 1002L, new BigDecimal("77000.00"),
                    1003L, new BigDecimal("126000.00"), 1004L, new BigDecimal("130000.00"),
                    1005L, new BigDecimal("152000.00"), 1006L, new BigDecimal("90000.00"),
                    1007L, new BigDecimal("110000.00"), 1008L, new BigDecimal("125000.00"));

            // 4. Execute Section B DDL statements directly from docs/phase2/migrations/U2__phase2_rollback_manual.sql
            List<String> rollbackStatements = parseU2RollbackStatements(Path.of("docs/phase2/migrations/U2__phase2_rollback_manual.sql"));
            assertFalse(rollbackStatements.isEmpty());
            for (String stmt : rollbackStatements) {
                testDb.execute(stmt);
            }

            // 5. Verify post-rollback schema, FK enforcement, and 100% preserved data
            Set<String> postOrderIndexes = Set.copyOf(testDb.queryForList("""
                    SELECT DISTINCT INDEX_NAME FROM information_schema.STATISTICS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'orders'
                    """, String.class));
            assertTrue(postOrderIndexes.contains("fk_orders_user"), "Rollback must restore fk_orders_user index");
            assertFalse(postOrderIndexes.contains("idx_orders_user_status_created"));
            assertFalse(postOrderIndexes.contains("idx_orders_status_type_created"));

            assertEquals(0, testDb.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.COLUMNS
                    WHERE TABLE_SCHEMA = DATABASE() AND COLUMN_NAME = 'version'
                      AND TABLE_NAME IN ('foods', 'orders', 'cart_items')
                    """, Integer.class));
            assertEquals(0, testDb.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND CONSTRAINT_NAME IN ('chk_foods_stock_quantity', 'chk_foods_price',
                          'chk_cart_items_quantity', 'chk_order_items_quantity', 'chk_order_items_unit_price')
                    """, Integer.class));

            // Foreign key fk_orders_user must remain active and enforce integrity
            assertEquals(1, testDb.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'orders'
                      AND CONSTRAINT_NAME = 'fk_orders_user' AND CONSTRAINT_TYPE = 'FOREIGN KEY'
                    """, Integer.class));
            DataAccessException fkViolation = assertThrows(DataAccessException.class, () -> testDb.update("""
                    INSERT INTO orders (user_id, status, order_type, table_number, payment_method, created_at, updated_at)
                    VALUES (999999, 'PENDING', 'DINE_IN', 'B99', 'CASH', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                    """));
            SQLException fkCause = assertInstanceOf(SQLException.class, fkViolation.getMostSpecificCause());
            assertEquals(1452, fkCause.getErrorCode());

            expectedCounts.forEach((table, count) -> assertEquals(count,
                    testDb.queryForObject("SELECT COUNT(*) FROM " + table, Long.class), table));
            expectedTotals.forEach((orderId, expected) -> assertEquals(0, expected.compareTo(
                    testDb.queryForObject("SELECT COALESCE(SUM(unit_price * quantity), 0) FROM order_items WHERE order_id = ?",
                            BigDecimal.class, orderId))));

            // 6. Verify clean re-migration back to V2 after clearing V2 Flyway record
            testDb.update("DELETE FROM flyway_schema_history WHERE version = '2'");
            Flyway.configure()
                    .dataSource(testDs)
                    .locations("classpath:db/migration")
                    .validateOnMigrate(true)
                    .callbacks(new Phase1BaselineValidator())
                    .load()
                    .migrate();
            assertEquals(3, testDb.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.COLUMNS
                    WHERE TABLE_SCHEMA = DATABASE() AND COLUMN_NAME = 'version'
                      AND TABLE_NAME IN ('foods', 'orders', 'cart_items')
                    """, Integer.class));
            expectedCounts.forEach((table, count) -> assertEquals(count,
                    testDb.queryForObject("SELECT COUNT(*) FROM " + table, Long.class), table));
            expectedTotals.forEach((orderId, expected) -> assertEquals(0, expected.compareTo(
                    testDb.queryForObject("SELECT COALESCE(SUM(unit_price * quantity), 0) FROM order_items WHERE order_id = ?",
                            BigDecimal.class, orderId))));
        } finally {
            rootDb.execute("DROP DATABASE IF EXISTS `" + schema + "`");
        }
    }

    private static List<String> parseU2RollbackStatements(Path scriptPath) throws Exception {
        String content = Files.readString(scriptPath);
        int sectionB = content.indexOf("-- SECTION B:");
        assertTrue(sectionB >= 0, "Missing SECTION B marker in U2 script");
        String body = content.substring(sectionB);
        StringBuilder cleaned = new StringBuilder();
        for (String line : body.lines().toList()) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("--") && !trimmed.isEmpty()) {
                cleaned.append(trimmed).append(' ');
            }
        }
        List<String> statements = new ArrayList<>();
        for (String part : cleaned.toString().split(";")) {
            String sql = part.trim();
            if (!sql.isEmpty()) {
                statements.add(sql);
            }
        }
        return statements;
    }

    @Test
    void orderListingUsesConstantQueryCountWithoutHhh000104AndPreservesTotalsAndOrder() {
        insertAdditionalMultiItemOrders(30);

        Logger hibernateLogger = (Logger) LoggerFactory.getLogger("org.hibernate");
        ListAppender<ILoggingEvent> logAppender = new ListAppender<>();
        logAppender.start();
        hibernateLogger.addAppender(logAppender);

        try {
            Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
            stats.setStatisticsEnabled(true);

            Map<Long, BigDecimal> expectedTotalsByOrderId = db.queryForList("""
                    SELECT order_id, SUM(unit_price * quantity) AS total
                    FROM order_items
                    GROUP BY order_id
                    """).stream().collect(Collectors.toMap(
                    row -> ((Number) row.get("order_id")).longValue(),
                    row -> (BigDecimal) row.get("total")));

            for (int pageSize : List.of(1, 5, 20, 50)) {
                stats.clear();
                OrderPage customerPage = orderService.list(4L, Role.CUSTOMER, null, null, 0, pageSize);
                long customerQueries = stats.getPrepareStatementCount();
                assertTrue(customerQueries <= 3,
                        "Expected <= 3 SQL queries for customer list pageSize=" + pageSize + ", got " + customerQueries);
                assertFalse(customerPage.content().isEmpty());
                assertOrderPageIntegrity(customerPage, expectedTotalsByOrderId);

                stats.clear();
                OrderPage employeePage = orderService.list(2L, Role.EMPLOYEE, null, null, 0, pageSize);
                long employeeQueries = stats.getPrepareStatementCount();
                assertTrue(employeeQueries <= 3,
                        "Expected <= 3 SQL queries for employee list pageSize=" + pageSize + ", got " + employeeQueries);
                assertFalse(employeePage.content().isEmpty());
                assertOrderPageIntegrity(employeePage, expectedTotalsByOrderId);
            }

            stats.clear();
            OrderPage outOfBoundsPage = orderService.list(4L, Role.CUSTOMER, null, null, 1000, 20);
            assertTrue(outOfBoundsPage.content().isEmpty());
            assertTrue(stats.getPrepareStatementCount() <= 2,
                    "Expected <= 2 SQL queries when findPageIds is empty, got " + stats.getPrepareStatementCount());

            stats.clear();
            OrderPage emptyFilterPage = orderService.list(2L, Role.EMPLOYEE, OrderStatus.SHIPPING, OrderType.DINE_IN, 0, 20);
            assertTrue(emptyFilterPage.content().isEmpty());
            assertTrue(stats.getPrepareStatementCount() <= 2,
                    "Expected <= 2 SQL queries for empty filter match, got " + stats.getPrepareStatementCount());

            boolean hasHhh000104 = logAppender.list.stream()
                    .anyMatch(event -> event.getFormattedMessage().contains("HHH000104")
                            || event.getFormattedMessage().contains("firstResult/maxResults specified with collection fetch"));
            assertFalse(hasHhh000104, "HHH000104 in-memory pagination warning must never occur");
        } finally {
            hibernateLogger.detachAppender(logAppender);
        }
    }

    @Test
    void atomicRepositoryHelpersSyncOnlyTargetEntityInL1CacheAndRespectVersions() {
        Instant t1 = Instant.parse("2026-10-01T10:00:00Z");
        Instant t2 = t1.plus(5, ChronoUnit.MINUTES);
        Instant t3 = t2.plus(5, ChronoUnit.MINUTES);
        Instant t4 = t3.plus(5, ChronoUnit.MINUTES);

        transactions.executeWithoutResult(status -> {
            User user = userRepository.findById(4L).orElseThrow();
            Cart cart = cartRepository.findByUserId(4L).orElseThrow();
            Food food = foodRepository.findById(1L).orElseThrow();
            int initialStock = food.getStockQuantity();
            long initialVersion = food.getVersion();

            assertEquals(4L, userRepository.lockIdForUpdate(4L).orElseThrow());

            assertEquals(1, foodRepository.decrementStockAtomic(1L, 3));
            assertTrue(entityManager.contains(user), "Unrelated User must stay managed in L1 cache");
            assertTrue(entityManager.contains(cart), "Unrelated Cart must stay managed in L1 cache");
            assertEquals(initialStock - 3, food.getStockQuantity());
            assertEquals(initialVersion + 1, food.getVersion());

            assertEquals(0, foodRepository.decrementStockAtomic(1L, 999_999));
            assertEquals(0, foodRepository.decrementStockAtomic(12L, 1));
            assertEquals(1, foodRepository.incrementStockAtomic(12L, 2));
            assertEquals(1, foodRepository.incrementStockAtomic(1L, 3));
            assertEquals(initialStock, food.getStockQuantity());
            assertEquals(initialVersion + 2, food.getVersion());
        });

        transactions.executeWithoutResult(status -> {
            Order order = orderRepository.findById(1001L).orElseThrow();
            assertEquals(OrderStatus.PENDING, order.getStatus());
            assertEquals(0L, order.getVersion());

            assertEquals(0, orderRepository.confirmOrderAtomic(1001L, 2L, 99L, t1));
            assertEquals(1, orderRepository.confirmOrderAtomic(1001L, 2L, 0L, t1));
            assertEquals(OrderStatus.CONFIRMED, order.getStatus());
            assertEquals(2L, order.getConfirmedBy());
            assertEquals(t1, order.getConfirmedAt());
            assertEquals(1L, order.getVersion());

            assertEquals(1, orderRepository.advanceStatusAtomic(
                    1001L, OrderStatus.CONFIRMED, OrderStatus.PROCESSING, 1L, t2, null));
            assertEquals(OrderStatus.PROCESSING, order.getStatus());
            assertNull(order.getCompletedAt());
            assertEquals(2L, order.getVersion());

            assertEquals(0, orderRepository.cancelOrderAtomic(1001L, List.of(OrderStatus.PENDING), 2L, t3));
            assertEquals(1, orderRepository.cancelOrderAtomic(
                    1001L, List.of(OrderStatus.PENDING, OrderStatus.CONFIRMED, OrderStatus.PROCESSING), 2L, t3));
            assertEquals(OrderStatus.CANCELLED, order.getStatus());
            assertEquals(t3, order.getCancelledAt());
            assertEquals(2L, order.getConfirmedBy());
            assertEquals(3L, order.getVersion());

            Order shippingOrder = orderRepository.findById(1004L).orElseThrow();
            assertEquals(1, orderRepository.advanceStatusAtomic(
                    1004L, OrderStatus.SHIPPING, OrderStatus.COMPLETED, shippingOrder.getVersion(), t4, t4));
            assertEquals(OrderStatus.COMPLETED, shippingOrder.getStatus());
            assertEquals(t4, shippingOrder.getCompletedAt());
        });
    }

    @Test
    void explainQueriesVerifyMysql84PlansForFoodsAndOrders() {
        insertAdditionalMultiItemOrders(30);
        db.execute("ANALYZE TABLE foods, orders, order_items");

        List<Map<String, Object>> foodsCategoryPlan = explainAndLog("foods_active_category", """
                EXPLAIN SELECT * FROM foods
                WHERE status = 'ACTIVE' AND category_id = 1
                ORDER BY id
                """);
        assertPossibleOrUsedKey(foodsCategoryPlan, "foods", "idx_foods_status_cat_id");

        List<Map<String, Object>> foodsSearchPlan = explainAndLog("foods_search_active_category", """
                EXPLAIN SELECT * FROM foods
                WHERE status = 'ACTIVE' AND category_id = 1
                  AND (LOWER(name) LIKE '%phở%' OR LOWER(description) LIKE '%phở%')
                ORDER BY id
                """);
        assertPossibleOrUsedKey(foodsSearchPlan, "foods", "idx_foods_status_cat_id");

        List<Map<String, Object>> ordersCustomerPlan = explainAndLog("orders_customer_list", """
                EXPLAIN SELECT id FROM orders
                WHERE user_id = 4
                  AND status IN ('PENDING', 'CONFIRMED', 'PROCESSING', 'SHIPPING', 'COMPLETED', 'CANCELLED')
                ORDER BY created_at DESC, id DESC
                LIMIT 20
                """);
        assertPossibleOrUsedKey(ordersCustomerPlan, "orders", "idx_orders_user_status_created");

        List<Map<String, Object>> ordersEmployeePlan = explainAndLog("orders_employee_queue_delivery", """
                EXPLAIN SELECT id FROM orders
                WHERE status IN ('PENDING', 'CONFIRMED', 'PROCESSING', 'SHIPPING')
                  AND order_type = 'DELIVERY'
                ORDER BY created_at DESC, id DESC
                LIMIT 20
                """);
        assertPossibleOrUsedKey(ordersEmployeePlan, "orders", "idx_orders_status_type_created");

        List<Map<String, Object>> twoStageItemsPlan = explainAndLog("orders_two_stage_items_fetch", """
                EXPLAIN SELECT o.id, i.id
                FROM orders o
                LEFT JOIN order_items i ON o.id = i.order_id
                WHERE o.id IN (1001, 1002, 1003, 1004, 1005)
                ORDER BY o.created_at DESC, o.id DESC
                """);
        assertPossibleOrUsedKey(twoStageItemsPlan, "i", "uq_order_items_order_food");
    }

    private void insertAdditionalMultiItemOrders(int count) {
        Instant baseTime = Instant.parse("2026-10-01T00:00:00Z");
        for (int i = 0; i < count; i++) {
            long orderId = 2001L + i;
            long userId = (i % 2 == 0) ? 4L : 5L;
            OrderStatus status = switch (i % 5) {
                case 0 -> OrderStatus.PENDING;
                case 1 -> OrderStatus.CONFIRMED;
                case 2 -> OrderStatus.PROCESSING;
                case 3 -> OrderStatus.SHIPPING;
                default -> OrderStatus.COMPLETED;
            };
            OrderType type = (status == OrderStatus.SHIPPING || i % 2 == 1) ? OrderType.DELIVERY : OrderType.DINE_IN;
            LocalDateTime ts = LocalDateTime.ofInstant(baseTime.plus(i, ChronoUnit.MINUTES), ZoneOffset.UTC);
            db.update("""
                    INSERT INTO orders
                        (id, user_id, status, version, order_type, table_number, recipient_name, shipping_phone,
                         shipping_address, payment_method, confirmed_by, confirmed_at, completed_at, created_at, updated_at)
                    VALUES (?, ?, ?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    orderId,
                    userId,
                    status.name(),
                    type.name(),
                    type == OrderType.DINE_IN ? "B01" : null,
                    type == OrderType.DELIVERY ? "Khách Test" : null,
                    type == OrderType.DELIVERY ? "0900000004" : null,
                    type == OrderType.DELIVERY ? "Địa chỉ test" : null,
                    type == OrderType.DINE_IN ? "CASH" : "COD",
                    status == OrderStatus.PENDING ? null : 2L,
                    status == OrderStatus.PENDING ? null : ts,
                    status == OrderStatus.COMPLETED ? ts : null,
                    ts,
                    ts);

            db.update("""
                    INSERT INTO order_items (order_id, food_id, food_name, unit_price, quantity, created_at)
                    VALUES (?, 1, 'Phở bò tái', 65000.00, 2, ?),
                           (?, 5, 'Trà đào', 25000.00, 1, ?),
                           (?, 7, 'Cơm tấm sườn', 55000.00, 1, ?)
                    """,
                    orderId, ts,
                    orderId, ts,
                    orderId, ts);
        }
    }

    private static void assertOrderPageIntegrity(OrderPage page, Map<Long, BigDecimal> expectedTotalsByOrderId) {
        List<Instant> createdAts = new ArrayList<>();
        for (var dto : page.content()) {
            createdAts.add(dto.createdAt());
            assertFalse(dto.items().isEmpty(), "Order " + dto.id() + " must include hydrated items");
            BigDecimal expectedTotal = expectedTotalsByOrderId.get(dto.id());
            assertNotNull(expectedTotal, "Missing expected total for order " + dto.id());
            assertEquals(0, expectedTotal.compareTo(dto.totalAmount()), "Total mismatch for order " + dto.id());
        }
        List<Instant> sortedDesc = createdAts.stream().sorted(Comparator.reverseOrder()).toList();
        assertEquals(sortedDesc, createdAts, "Orders must preserve descending createdAt sequence");
    }

    private List<Map<String, Object>> explainAndLog(String label, String sql) {
        List<Map<String, Object>> rows = db.queryForList(sql);
        System.out.println("=== EXPLAIN [" + label + "] ===");
        for (Map<String, Object> row : rows) {
            System.out.printf("  table=%s type=%s possible_keys=%s key=%s key_len=%s ref=%s rows=%s Extra=%s%n",
                    row.get("table"), row.get("type"), row.get("possible_keys"),
                    row.get("key"), row.get("key_len"), row.get("ref"),
                    row.get("rows"), row.get("Extra"));
        }
        return rows;
    }

    private static void assertPossibleOrUsedKey(List<Map<String, Object>> planRows, String tableAlias, String expectedIndex) {
        Map<String, Object> row = planRows.stream()
                .filter(r -> tableAlias.equals(String.valueOf(r.get("table"))))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No EXPLAIN row for table " + tableAlias));
        String key = row.get("key") == null ? "" : row.get("key").toString();
        String possibleKeys = row.get("possible_keys") == null ? "" : row.get("possible_keys").toString();
        assertTrue(key.contains(expectedIndex) || possibleKeys.contains(expectedIndex),
                "Expected index " + expectedIndex + " in key/possible_keys for table " + tableAlias
                        + ", got key=" + key + ", possible_keys=" + possibleKeys);
    }

    private static void rejectCheck(JdbcTemplate jdbc, String expectedConstraintName, String sql) {
        DataAccessException failure = assertThrows(DataAccessException.class, () -> jdbc.update(sql), sql);
        SQLException cause = assertInstanceOf(SQLException.class, failure.getMostSpecificCause());
        assertEquals(3819, cause.getErrorCode(), "Expected MySQL CHECK constraint violation 3819: " + cause.getMessage());
        assertTrue(cause.getMessage().contains(expectedConstraintName),
                "Expected constraint " + expectedConstraintName + " in error: " + cause.getMessage());
    }

    private static Boolean toBoolean(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof Number n) {
            return n.intValue() != 0;
        }
        return Boolean.parseBoolean(String.valueOf(value));
    }
}
