package org.example;

import org.example.entity.Food;
import org.example.repository.FoodRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

/** Tìm kiếm bằng FULLTEXT ngram phải trả đúng kết quả của truy vấn LIKE. */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class FoodSearchIntegrationTest {
    @Container static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("food_search").withInitScript("db/schema.sql");

    @DynamicPropertySource static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", MYSQL::getUsername);
        properties.add("spring.datasource.password", MYSQL::getPassword);
        TestAuthKeys.register(properties);
    }

    private static final List<String> KEYWORDS = List.of(
            "phở", "Phở", "PHỞ", "pho", "gà", "bò", "cá", "cơm tấm", "Cơm  tấm", "chay", "trà đào", "đào",
            "nấm", "bánh mì", "ByteMe", "sữa", "đậu", "ha", "ay", "an", "in", "is", "the", "50",
            "x", "à", "%", "_", "!", "\"", "+bò", "bò*", "-gà", "(gà)", "a b", "~", "@gà", "50%_off!");

    @Autowired JdbcTemplate db;
    @Autowired NamedParameterJdbcTemplate namedDb;
    @Autowired FoodRepository foods;

    @BeforeEach void seed() {
        for (String table : List.of("order_items", "orders", "cart_items", "carts", "foods", "categories", "users"))
            db.update("DELETE FROM " + table);
        new ResourceDatabasePopulator(new ClassPathResource("db/seed.sql"))
                .execute(Objects.requireNonNull(db.getDataSource()));
    }

    @Test void fulltextSearchReturnsExactlyTheLegacyLikeResults() {
        for (Long categoryId : new Long[]{null, 1L, 2L, 4L}) {
            for (String keyword : KEYWORDS) {
                assertEquals(ids(foods.searchActiveLike(FoodRepository.escapeLike(keyword), categoryId)),
                        ids(foods.searchActive(keyword, categoryId)), keyword + " / category " + categoryId);
            }
        }
    }

    @Test void fulltextFindsShortVietnameseWordsAndIgnoresInactiveFoods() {
        assertEquals(List.of(1L, 2L), ids(foods.searchActive("phở", null)));
        // Khớp chuỗi con như LIKE: món 6 có "ngày" trong mô tả.
        assertEquals(List.of(2L, 6L, 8L), ids(foods.searchActive("gà", null)));
        assertEquals(List.of(13L, 15L, 16L), ids(foods.searchActive("chay", null)));
        // "an" chứa stopword "a": chỉ tìm được khi index tạo với stopword tắt.
        assertFalse(foods.searchActive("an", null).isEmpty());
        assertEquals(List.of(7L), ids(foods.searchActive("cơm tấm", null)));
        assertTrue(foods.searchActive("flan", null).isEmpty(), "Bánh flan đã ngừng bán");
        // Phân biệt dấu như collation utf8mb4_0900_as_ci.
        assertTrue(foods.searchActive("pho", null).isEmpty());
    }

    @Test void fulltextQueryUsesTheFulltextIndex() {
        var plan = namedDb.queryForList("EXPLAIN " + FoodRepository.FULLTEXT_SEARCH, new MapSqlParameterSource()
                .addValue("phrase", "\"gà\"").addValue("pattern", "gà").addValue("categoryId", null));
        assertEquals("fulltext", plan.getFirst().get("type"), plan.toString());
        assertEquals("idx_foods_search", plan.getFirst().get("key"), plan.toString());
    }

    @Test void searchStaysCompleteAfterTheFoodsTableIsRebuilt() {
        // Mật khẩu root của Testcontainers trùng mật khẩu user. Biến GLOBAL thay cho cờ của server trong compose.yaml.
        var root = new JdbcTemplate(new DriverManagerDataSource(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword()));
        root.execute("SET GLOBAL innodb_ft_enable_stopword = OFF");
        try {
            root.execute("ALTER TABLE foods FORCE"); // mỗi lệnh mở kết nối mới, nên nhận giá trị GLOBAL
        } finally {
            root.execute("SET GLOBAL innodb_ft_enable_stopword = ON");
        }
        fulltextSearchReturnsExactlyTheLegacyLikeResults();
    }

    @Test void performanceIndexesExist() {
        var indexes = db.queryForList("""
                SELECT table_name AS t, index_name AS i, GROUP_CONCAT(column_name ORDER BY seq_in_index) AS c
                FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND index_name LIKE 'idx\\_%'
                GROUP BY table_name, index_name ORDER BY table_name, index_name""");
        assertEquals(List.of(
                Map.of("t", "foods", "i", "idx_foods_category_status", "c", "category_id,status"),
                Map.of("t", "foods", "i", "idx_foods_search", "c", "name,description"),
                Map.of("t", "orders", "i", "idx_orders_created", "c", "created_at"),
                Map.of("t", "orders", "i", "idx_orders_status_created", "c", "status,created_at"),
                Map.of("t", "orders", "i", "idx_orders_user_created", "c", "user_id,created_at")),
                indexes.stream().map(row -> Map.of("t", row.get("t"), "i", row.get("i"), "c", row.get("c"))).toList());
    }

    @Test void onlyPlainWordsOfTwoOrMoreCharactersUseFulltext() {
        for (String keyword : List.of("gà", "cơm tấm", "Cơm  tấm", "50", "ByteMe"))
            assertTrue(FoodRepository.canUseFulltext(keyword), keyword);
        for (String keyword : List.of("", " ", "x", "a b", "gà x", "%", "_", "!", "\"gà\"", "+bò", "bò*", "-gà", "(gà)", "@gà", "50%"))
            assertFalse(FoodRepository.canUseFulltext(keyword), keyword);
        assertEquals("50!%!_off!!", FoodRepository.escapeLike("50%_off!"));
    }

    private static List<Long> ids(List<Food> result) {
        return result.stream().map(Food::getId).toList();
    }
}
