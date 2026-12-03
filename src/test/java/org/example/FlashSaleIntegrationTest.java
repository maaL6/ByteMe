package org.example;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.service.FlashSaleService;
import org.example.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.AnonymousQueue;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "byteme.flash-sale.messaging-enabled=true",
        "byteme.flash-sale.outbox-delay-ms=100",
        "byteme.notifications.enabled=true",
        "byteme.notifications.outbox-delay-ms=100"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext
@Testcontainers
class FlashSaleIntegrationTest {

    @Container static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("flash_sale_test").withInitScript("db/schema.sql");
    @Container static final GenericContainer<?> RABBIT = new GenericContainer<>("rabbitmq:4.1-alpine")
            .withEnv("RABBITMQ_DEFAULT_USER", "byteme")
            .withEnv("RABBITMQ_DEFAULT_PASS", "flash-sale-test")
            .withExposedPorts(5672);

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.rabbitmq.host", RABBIT::getHost);
        registry.add("spring.rabbitmq.port", () -> RABBIT.getMappedPort(5672));
        registry.add("spring.rabbitmq.username", () -> "byteme");
        registry.add("spring.rabbitmq.password", () -> "flash-sale-test");
        TestAuthKeys.register(registry);
    }

    private static final String FULFILLMENT = """
            {"orderType":"DINE_IN","paymentMethod":"CASH","tableNumber":"B05"}""";
    private static final long FOOD_ID = 1L;

    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired FlashSaleService sales;
    @Autowired OrderService orders;
    @Autowired TransactionTemplate transactions;
    @Autowired RabbitListenerEndpointRegistry listeners;
    @Autowired AmqpAdmin rabbitAdmin;
    @Autowired RabbitTemplate rabbit;

    @BeforeEach
    void seed() {
        for (String table : List.of("customer_notifications", "order_event_outbox",
                "flash_sale_outbox", "flash_sale_order_requests", "flash_sales",
                "order_items", "orders", "cart_items", "carts", "foods", "categories", "users")) {
            db.update("DELETE FROM " + table);
        }
        new ResourceDatabasePopulator(new ClassPathResource("db/seed.sql"))
                .execute(Objects.requireNonNull(db.getDataSource()));
        db.update("UPDATE foods SET stock_quantity = 50 WHERE id = ?", FOOD_ID);
    }

    @Test
    void rabbitBuffersTwoHundredRequestsAndCreatesExactlyFiftyOrders() throws Exception {
        String admin = token("admin");
        String buyer = token("an.customer");
        String other = token("binh.customer");
        UUID sale = createSale(admin, 50);
        mvc.perform(get("/api/flash-sales")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(sale.toString()));
        mvc.perform(post("/api/flash-sales").header("Authorization", buyer).contentType("application/json")
                .content("{}")).andExpect(status().isForbidden());

        UUID first;
        listeners.stop();
        try {
            first = request(sale, buyer, "sale-0", FULFILLMENT, 202);
            assertEquals(first, request(sale, buyer, "sale-0", FULFILLMENT, 202));
            request(sale, buyer, "sale-0", FULFILLMENT.replace("B05", "B07"), 409);
            mvc.perform(get("/api/flash-sale-order-requests/{id}", first).header("Authorization", other))
                    .andExpect(status().isNotFound());

            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                List<Future<UUID>> jobs = new ArrayList<>();
                for (int i = 1; i < 200; i++) {
                    String key = "sale-" + i;
                    jobs.add(pool.submit(() -> request(sale, buyer, key, FULFILLMENT, 202)));
                }
                for (var job : jobs) job.get(40, TimeUnit.SECONDS);
            }
            assertEquals(200, count("SELECT COUNT(*) FROM flash_sale_order_requests WHERE status = 'PENDING'"));
            assertEquals(50, count("SELECT stock_quantity FROM foods WHERE id = 1"));
        } finally {
            listeners.start();
        }

        await().atMost(Duration.ofSeconds(90)).untilAsserted(() ->
                assertEquals(200, count("SELECT COUNT(*) FROM flash_sale_order_requests WHERE status <> 'PENDING'")));
        assertEquals(50, count("SELECT COUNT(*) FROM flash_sale_order_requests WHERE status = 'SUCCEEDED'"));
        assertEquals(150, count("SELECT COUNT(*) FROM flash_sale_order_requests WHERE rejection_code = 'SOLD_OUT'"));
        assertEquals(50, count("""
                SELECT COUNT(*) FROM flash_sale_order_requests r
                JOIN order_items i ON i.order_id = r.order_id
                WHERE i.food_id = 1 AND i.quantity = 1 AND i.unit_price = 49000
                """));
        assertEquals(0, count("SELECT stock_quantity FROM foods WHERE id = 1"));
        assertEquals(0, count("SELECT remaining FROM flash_sales"));
        assertEquals(first, request(sale, buyer, "sale-0", FULFILLMENT, 200));
        sales.process(first);
        assertEquals(50, count("SELECT COUNT(*) FROM flash_sale_order_requests WHERE order_id IS NOT NULL"));
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            assertEquals(50, count("SELECT COUNT(*) FROM customer_notifications WHERE payload->>'$.type' = 'FLASH_SALE_SUCCEEDED'"));
            assertEquals(150, count("SELECT COUNT(*) FROM customer_notifications WHERE payload->>'$.rejectionCode' = 'SOLD_OUT'"));
            assertEquals(0, count("SELECT COUNT(*) FROM order_event_outbox"));
        });
    }

    @Test
    void acceptingWhileRabbitIsStoppedKeepsOutboxUntilRecovery() throws Exception {
        String buyer = token("an.customer");
        UUID sale = createSale(token("admin"), 1);
        UUID requestId;
        assertEquals(0, RABBIT.execInContainer("rabbitmqctl", "stop_app").getExitCode());
        try {
            requestId = request(sale, buyer, "broker-stopped", FULFILLMENT, 202);
            assertEquals(1, count("SELECT COUNT(*) FROM flash_sale_outbox"));
        } finally {
            assertEquals(0, RABBIT.execInContainer("rabbitmqctl", "start_app").getExitCode());
        }
        await().atMost(Duration.ofSeconds(45)).untilAsserted(() ->
                mvc.perform(get("/api/flash-sale-order-requests/{id}", requestId).header("Authorization", buyer))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUCCEEDED")));
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertEquals(0, count("SELECT COUNT(*) FROM flash_sale_outbox")));
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            assertEquals(1, count("SELECT COUNT(*) FROM customer_notifications"));
            assertEquals(0, count("SELECT COUNT(*) FROM order_event_outbox"));
        });
    }

    @Test
    void orderStatusCommitsWhileNotificationWorkerIsStoppedAndReplayKeepsOneInboxEntry() throws Exception {
        String buyer = token("an.customer");
        String other = token("binh.customer");
        String employee = token("huong.employee");
        transactions.executeWithoutResult(transaction -> {
            orders.confirm(2L, 1001L);
            transaction.setRollbackOnly();
        });
        assertEquals("PENDING", db.queryForObject("SELECT status FROM orders WHERE id = 1001", String.class));
        assertEquals(0, count("SELECT COUNT(*) FROM order_event_outbox"));
        var worker = Objects.requireNonNull(listeners.getListenerContainer("customerNotifications"));
        var auditQueue = new AnonymousQueue();
        var exchange = new TopicExchange("byteme.order-events");
        rabbitAdmin.declareQueue(auditQueue);
        rabbitAdmin.declareBinding(BindingBuilder.bind(auditQueue).to(exchange).with("orders.status.changed"));

        try {
            worker.stop();
            mvc.perform(post("/api/orders/1001/confirm").header("Authorization", employee))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CONFIRMED"));
            mvc.perform(get("/api/notifications").header("Authorization", buyer))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
            var event = rabbit.receive(auditQueue.getName(), 10000);
            assertNotNull(event);

            worker.start();
            await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                    mvc.perform(get("/api/notifications").header("Authorization", buyer))
                            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                            .andExpect(jsonPath("$[0].type").value("ORDER_STATUS_CHANGED"))
                            .andExpect(jsonPath("$[0].orderStatus").value("CONFIRMED"))
                            .andExpect(jsonPath("$[0].orderId").value(1001)));

            String notificationId = event.getMessageProperties().getMessageId();
            mvc.perform(get("/api/notifications").header("Authorization", other))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
            mvc.perform(put("/api/notifications/{id}/read", notificationId).header("Authorization", other))
                    .andExpect(status().isNotFound());
            mvc.perform(get("/api/notifications").header("Authorization", employee)).andExpect(status().isForbidden());
            mvc.perform(put("/api/notifications/{id}/read", notificationId).header("Authorization", buyer))
                    .andExpect(status().isNoContent());
            String readTimestamp = "SELECT read_at FROM customer_notifications WHERE event_id = ?";
            var firstRead = db.queryForObject(readTimestamp, LocalDateTime.class, notificationId);
            assertNotNull(firstRead);
            mvc.perform(put("/api/notifications/{id}/read", notificationId).header("Authorization", buyer))
                    .andExpect(status().isNoContent());

            var confirmation = new CorrelationData();
            rabbit.send("", "byteme.customer-notifications", event, confirmation);
            assertTrue(confirmation.getFuture().get(5, TimeUnit.SECONDS).isAck());
            await().atMost(Duration.ofSeconds(20)).during(Duration.ofMillis(600)).untilAsserted(() -> {
                assertEquals(0, Objects.requireNonNull(rabbitAdmin.getQueueInfo("byteme.customer-notifications")).getMessageCount());
                assertEquals(1, count("SELECT COUNT(*) FROM customer_notifications"));
                assertEquals(0, count("SELECT COUNT(*) FROM order_event_outbox"));
                assertEquals(firstRead, db.queryForObject(readTimestamp, LocalDateTime.class, notificationId));
                mvc.perform(get("/api/notifications").header("Authorization", buyer))
                        .andExpect(status().isOk()).andExpect(jsonPath("$[0].readAt").isString());
            });
        } finally {
            worker.start();
            rabbitAdmin.deleteQueue(auditQueue.getName());
        }
    }

    private long count(String sql) {
        return db.queryForObject(sql, Long.class);
    }

    private UUID createSale(String adminToken, int quota) throws Exception {
        Instant now = Instant.now();
        var response = mvc.perform(post("/api/flash-sales").header("Authorization", adminToken)
                .contentType("application/json").content("""
                        {"foodId":%d,"salePrice":49000,"quota":%d,"startsAt":"%s","endsAt":"%s"}
                        """.formatted(FOOD_ID, quota, now.minusSeconds(60), now.plusSeconds(600))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return UUID.fromString(json.readTree(response.getContentAsString()).get("id").asText());
    }

    private UUID request(UUID sale, String buyer, String key, String content, int expected) throws Exception {
        var action = mvc.perform(post("/api/flash-sales/{saleId}/order-requests", sale)
                .header("Authorization", buyer).header("Idempotency-Key", key)
                .contentType("application/json").content(content)).andExpect(status().is(expected));
        if (expected >= 400) {
            action.andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
            return null;
        }
        var response = action.andExpect(header().exists("Location")).andReturn().getResponse();
        return UUID.fromString(json.readTree(response.getContentAsString()).get("id").asText());
    }

    private String token(String account) throws Exception {
        var response = mvc.perform(post("/api/auth/token").contentType("application/json")
                .content("""
                        {"email":"%s@byteme.example","password":"ByteMeDemo!2026"}
                        """.formatted(account))).andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer " + json.readTree(response.getContentAsString()).get("accessToken").asText();
    }
}
