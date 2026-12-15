-- Thêm index của bảng foods và orders cho database tạo trước khi schema.sql có các index này.
-- Phải chạy TRƯỚC khi khởi động bản backend mới: tìm kiếm món cần index idx_foods_search.
-- Giữ nguyên dữ liệu; chạy lại nhiều lần được vì index đã có thì bỏ qua.
-- Tạo FULLTEXT chặn ghi vào bảng foods trong lúc chạy, nên chạy lúc ít người dùng.
--
--   docker compose up -d mysql
--   docker compose exec mysql sh -c 'mysql -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DATABASE" < /opt/byteme/upgrade-indexes.sql'
SET NAMES utf8mb4 COLLATE utf8mb4_0900_as_ci;
-- Xem giải thích về stopword trong schema.sql.
SET SESSION innodb_ft_enable_stopword = OFF;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics
        WHERE table_schema = DATABASE() AND table_name = 'foods' AND index_name = 'idx_foods_category_status'),
    'DO 0', 'ALTER TABLE `foods` ADD KEY `idx_foods_category_status` (`category_id`, `status`)');
PREPARE upgrade_statement FROM @ddl;
EXECUTE upgrade_statement;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics
        WHERE table_schema = DATABASE() AND table_name = 'foods' AND index_name = 'idx_foods_search'),
    'DO 0', 'ALTER TABLE `foods` ADD FULLTEXT KEY `idx_foods_search` (`name`, `description`) WITH PARSER ngram');
PREPARE upgrade_statement FROM @ddl;
EXECUTE upgrade_statement;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics
        WHERE table_schema = DATABASE() AND table_name = 'orders' AND index_name = 'idx_orders_user_created'),
    'DO 0', 'ALTER TABLE `orders` ADD KEY `idx_orders_user_created` (`user_id`, `created_at`)');
PREPARE upgrade_statement FROM @ddl;
EXECUTE upgrade_statement;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.statistics
        WHERE table_schema = DATABASE() AND table_name = 'orders' AND index_name = 'idx_orders_status_created'),
    'DO 0', 'ALTER TABLE `orders` ADD KEY `idx_orders_status_created` (`status`, `created_at`)');
PREPARE upgrade_statement FROM @ddl;
EXECUTE upgrade_statement;

DEALLOCATE PREPARE upgrade_statement;
