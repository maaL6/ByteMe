-- Use the same rows for both plans. Keep the user-id index available in phase 1.
CREATE TEMPORARY TABLE bench_orders_without_read_indexes LIKE orders;
ALTER TABLE bench_orders_without_read_indexes
    DROP INDEX ix_orders_status_created_id,
    DROP INDEX ix_orders_user_created,
    ADD INDEX bench_orders_user_id (user_id);
INSERT INTO bench_orders_without_read_indexes SELECT * FROM orders;
ANALYZE TABLE bench_orders_without_read_indexes, orders;
-- Employee queue, one requested status.
EXPLAIN ANALYZE SELECT o.* FROM bench_orders_without_read_indexes o
WHERE o.status = 'PENDING' ORDER BY o.created_at DESC, o.id DESC LIMIT 20;
EXPLAIN ANALYZE SELECT o.* FROM orders o
WHERE o.status = 'PENDING' ORDER BY o.created_at DESC, o.id DESC LIMIT 20;

-- Employee queue, default multiple statuses.
EXPLAIN ANALYZE SELECT o.* FROM bench_orders_without_read_indexes o
WHERE o.status IN ('PENDING', 'CONFIRMED', 'PROCESSING', 'SHIPPING')
ORDER BY o.created_at DESC, o.id DESC LIMIT 20;
EXPLAIN ANALYZE SELECT o.* FROM orders o
WHERE o.status IN ('PENDING', 'CONFIRMED', 'PROCESSING', 'SHIPPING')
ORDER BY o.created_at DESC, o.id DESC LIMIT 20;

-- Customer order history.
EXPLAIN ANALYZE SELECT o.* FROM bench_orders_without_read_indexes o
WHERE o.user_id = 10001 ORDER BY o.created_at DESC, o.id DESC LIMIT 20;
EXPLAIN ANALYZE SELECT o.* FROM orders o
WHERE o.user_id = 10001 ORDER BY o.created_at DESC, o.id DESC LIMIT 20;
