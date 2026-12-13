-- ============================================================================
-- ByteMe Phase 2: Manual Preflight Checks & Rollback DDL for V2 Migration
-- Target: MySQL 8.4 InnoDB
--
-- WARNING (MySQL DDL Implicit Commit):
--   In MySQL, DDL statements (ALTER TABLE, CREATE INDEX, DROP INDEX) execute an
--   IMPLICIT COMMIT before and after each statement. They CANNOT be rolled back
--   using START TRANSACTION / ROLLBACK.
--   If V2 fails mid-way on a non-disposable database, restore from your
--   pre-migration mysqldump backup OR inspect the partial state below and run
--   only the applicable rollback statements, followed by `flyway repair` (or
--   removing the failed V2 row from `flyway_schema_history`).
-- ============================================================================

-- ----------------------------------------------------------------------------
-- SECTION A: PREFLIGHT CHECKS BEFORE RUNNING V2 ON AN EXISTING PHASE 1 DB
-- All 3 violation counts MUST be 0 before applying V2__phase2_concurrency_and_constraints.sql
-- ----------------------------------------------------------------------------
SELECT COUNT(*) AS invalid_foods_count
FROM `foods`
WHERE `stock_quantity` < 0 OR `price` <= 0.00;

SELECT COUNT(*) AS invalid_cart_items_count
FROM `cart_items`
WHERE `quantity` <= 0;

SELECT COUNT(*) AS invalid_order_items_count
FROM `order_items`
WHERE `quantity` <= 0 OR `unit_price` < 0.00;

-- Check whether any V2 columns, constraints, or indexes already exist
SELECT TABLE_NAME, COLUMN_NAME, DATA_TYPE, COLUMN_DEFAULT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND COLUMN_NAME = 'version'
  AND TABLE_NAME IN ('foods', 'orders', 'cart_items');

SELECT TABLE_NAME, CONSTRAINT_NAME, CONSTRAINT_TYPE
FROM information_schema.TABLE_CONSTRAINTS
WHERE TABLE_SCHEMA = DATABASE()
  AND CONSTRAINT_NAME IN (
      'chk_foods_stock_quantity',
      'chk_foods_price',
      'chk_cart_items_quantity',
      'chk_order_items_quantity',
      'chk_order_items_unit_price'
  );

SELECT TABLE_NAME, INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS index_columns
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND INDEX_NAME IN (
      'fk_orders_user',
      'idx_foods_status_cat_id',
      'idx_orders_user_status_created',
      'idx_orders_status_type_created'
  )
GROUP BY TABLE_NAME, INDEX_NAME;

-- ----------------------------------------------------------------------------
-- SECTION B: MANUAL ROLLBACK DDL (REVERSES V2 IN REVERSE ORDER)
-- Run ONLY the statements corresponding to objects that exist in the schema.
-- Note: Each statement commits implicitly in MySQL 8.4.
-- Note: Creating `fk_orders_user` MUST happen BEFORE dropping `idx_orders_user_status_created`
--       because MySQL 8.4 InnoDB implicitly dropped `fk_orders_user` during V2 and bound
--       foreign key `fk_orders_user` to `idx_orders_user_status_created` (otherwise ERROR 1553).
-- ----------------------------------------------------------------------------

-- 1. Restore implicit FK index on orders(user_id) and drop composite indexes added in V2
DROP INDEX `idx_orders_status_type_created` ON `orders`;
CREATE INDEX `fk_orders_user` ON `orders` (`user_id`);
DROP INDEX `idx_orders_user_status_created` ON `orders`;
DROP INDEX `idx_foods_status_cat_id` ON `foods`;

-- 2. Drop CHECK constraints added in V2
ALTER TABLE `order_items` DROP CHECK `chk_order_items_unit_price`;
ALTER TABLE `order_items` DROP CHECK `chk_order_items_quantity`;
ALTER TABLE `cart_items` DROP CHECK `chk_cart_items_quantity`;
ALTER TABLE `foods` DROP CHECK `chk_foods_price`;
ALTER TABLE `foods` DROP CHECK `chk_foods_stock_quantity`;

-- 3. Drop optimistic locking version columns added in V2
ALTER TABLE `cart_items` DROP COLUMN `version`;
ALTER TABLE `orders` DROP COLUMN `version`;
ALTER TABLE `foods` DROP COLUMN `version`;

-- 4. (Optional, if reverting Flyway metadata manually after restoring/reverting V2)
-- DELETE FROM `flyway_schema_history` WHERE `version` = '2';
