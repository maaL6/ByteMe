package org.example.consistency;

import org.example.TestAuthKeys;
import org.example.common.BusinessException;
import org.example.dto.AddToCartRequest;
import org.example.dto.CreateOrderRequest;
import org.example.entity.OrderType;
import org.example.entity.PaymentMethod;
import org.example.service.CartService;
import org.example.service.FoodService;
import org.example.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ADR-05: chạy với đúng cấu hình kết nối của môi trường thật (autocommit=false trong pool,
 * Hibernate bỏ qua SET autocommit, READ COMMITTED, readOnly không gửi xuống server).
 * Kiểm tra bằng một kết nối JDBC độc lập rằng lệnh ghi qua service được COMMIT thật,
 * còn checkout lỗi giữa chừng thì không để lại header đơn hay làm mất giỏ.
 */
@SpringBootTest(properties = {
        "spring.datasource.hikari.auto-commit=false",
        "spring.jpa.properties.hibernate.connection.provider_disables_autocommit=true"
})
@ActiveProfiles("test")
class ProductionConnectionSettingsTest {
    static { AbstractIntegrationTest.MYSQL.isRunning(); }

    @DynamicPropertySource static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", AbstractIntegrationTest.MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", AbstractIntegrationTest.MYSQL::getUsername);
        properties.add("spring.datasource.password", AbstractIntegrationTest.MYSQL::getPassword);
        TestAuthKeys.register(properties);
    }

    @Autowired CartService carts;
    @Autowired OrderService orders;
    @Autowired FoodService foods;

    private static Connection independent() throws Exception {
        var mysql = AbstractIntegrationTest.MYSQL;
        Connection c = DriverManager.getConnection(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
        c.setAutoCommit(true);
        return c;
    }

    private static long scalar(String sql) throws Exception {
        try (Connection c = independent(); Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            r.next();
            return r.getLong(1);
        }
    }

    @BeforeEach void seed() throws Exception {
        try (Connection c = independent(); Statement s = c.createStatement()) {
            for (String table : new String[] {"order_items", "orders", "cart_items", "carts", "foods", "categories", "users"})
                s.executeUpdate("DELETE FROM " + table);
        }
        try (Connection c = independent()) {
            new ResourceDatabasePopulator(new ClassPathResource("db/seed.sql"))
                    .execute(new SingleConnectionDataSource(c, true));
        }
        try (Connection c = independent(); Statement s = c.createStatement()) {
            s.executeUpdate("DELETE ci FROM cart_items ci JOIN carts c ON c.id = ci.cart_id WHERE c.user_id = 5");
        }
    }

    @Test void serviceWritesAreCommittedAndFailedCheckoutLeavesNothing() throws Exception {
        long stockBefore = scalar("SELECT stock_quantity FROM foods WHERE id = 1");
        long ordersBefore = scalar("SELECT COUNT(*) FROM orders");

        carts.addToCart(5, new AddToCartRequest(1L, 2));
        assertEquals(2, scalar("SELECT COALESCE(SUM(ci.quantity),0) FROM cart_items ci JOIN carts c ON c.id = ci.cart_id WHERE c.user_id = 5"),
                "thêm giỏ phải được commit dù pool tắt autocommit");

        var request = new CreateOrderRequest(OrderType.DINE_IN, "B05", null, null, null, PaymentMethod.CASH, null);
        var order = orders.create(5, request);
        assertEquals(ordersBefore + 1, scalar("SELECT COUNT(*) FROM orders"));
        assertEquals(2, scalar("SELECT SUM(quantity) FROM order_items WHERE order_id = " + order.id()));
        assertEquals(stockBefore - 2, scalar("SELECT stock_quantity FROM foods WHERE id = 1"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM cart_items ci JOIN carts c ON c.id = ci.cart_id WHERE c.user_id = 5"));

        // Checkout lỗi ở bước trừ kho (món đã ngừng bán) sau khi đã chèn header và dọn giỏ:
        // phải rollback cả hai.
        carts.addToCart(5, new AddToCartRequest(2L, 1));
        try (Connection c = independent(); Statement s = c.createStatement()) {
            s.executeUpdate("UPDATE foods SET status = 'INACTIVE' WHERE id = 2");
        }
        var error = assertThrows(BusinessException.class, () -> orders.create(5, request));
        assertEquals("FOOD_UNAVAILABLE", error.code());
        assertEquals(ordersBefore + 1, scalar("SELECT COUNT(*) FROM orders"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM cart_items ci JOIN carts c ON c.id = ci.cart_id WHERE c.user_id = 5"));

        // Đọc chỉ-đọc vẫn đúng sau các transaction trên cùng pool.
        assertEquals(stockBefore - 2, foods.getFoodById(1L).stockQuantity().longValue());
    }
}
