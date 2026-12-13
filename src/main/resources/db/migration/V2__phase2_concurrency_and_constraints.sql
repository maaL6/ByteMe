-- ByteMe Phase 2: Concurrency version columns, integrity CHECK constraints, and composite indexes.
-- Target engine: MySQL 8.4 InnoDB.
-- Note: MySQL DDL statements perform an implicit commit; take a mysqldump backup before migrating existing DBs.

-- 1. Optimistic locking version columns
ALTER TABLE `foods` ADD COLUMN `version` BIGINT NOT NULL DEFAULT 0 AFTER `status`;
ALTER TABLE `orders` ADD COLUMN `version` BIGINT NOT NULL DEFAULT 0 AFTER `status`;
ALTER TABLE `cart_items` ADD COLUMN `version` BIGINT NOT NULL DEFAULT 0 AFTER `quantity`;

-- 2. Defense-in-depth CHECK constraints
ALTER TABLE `foods` ADD CONSTRAINT `chk_foods_stock_quantity` CHECK (`stock_quantity` >= 0);
ALTER TABLE `foods` ADD CONSTRAINT `chk_foods_price` CHECK (`price` > 0.00);
ALTER TABLE `cart_items` ADD CONSTRAINT `chk_cart_items_quantity` CHECK (`quantity` > 0);
ALTER TABLE `order_items` ADD CONSTRAINT `chk_order_items_quantity` CHECK (`quantity` > 0);
ALTER TABLE `order_items` ADD CONSTRAINT `chk_order_items_unit_price` CHECK (`unit_price` >= 0.00);

-- 3. Non-duplicate composite indexes for read paths
-- Note: order_items already has uq_order_items_order_food (order_id, food_id), so order_id is already indexed.
CREATE INDEX `idx_foods_status_cat_id` ON `foods` (`status`, `category_id`, `id`);
CREATE INDEX `idx_orders_user_status_created` ON `orders` (`user_id`, `status`, `created_at` DESC, `id` DESC);
CREATE INDEX `idx_orders_status_type_created` ON `orders` (`status`, `order_type`, `created_at` DESC, `id` DESC);
