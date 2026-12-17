package org.example.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Dừng app ngay lúc khởi động nếu database thiếu index tìm kiếm món. Nếu không, app vẫn chạy bình thường
 * nhưng mọi lượt tìm kiếm bằng {@link FoodRepository#FULLTEXT_SEARCH} trả lỗi 500.
 */
@Component
public class FoodSearchIndexCheck {
    public FoodSearchIndexCheck(JdbcTemplate db) {
        Integer columns = db.queryForObject("""
                SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'foods'
                  AND index_name = 'idx_foods_search' AND index_type = 'FULLTEXT'""", Integer.class);
        if (columns == null || columns == 0) {
            throw new IllegalStateException("Database thiếu index idx_foods_search của bảng foods. "
                    + "Chạy: docker compose run --rm upgrade-indexes "
                    + "(hoặc nạp src/main/resources/db/upgrade-indexes.sql), rồi khởi động lại.");
        }
    }
}
