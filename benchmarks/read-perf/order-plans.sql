-- Run on the benchmark dataset. IGNORE INDEX simulates a plan without the new indexes.
-- Employee queue, one requested status.
EXPLAIN ANALYZE SELECT o.* FROM orders o IGNORE INDEX (ix_orders_status_created_id, ix_orders_user_created)
WHERE o.status = 'PENDING' ORDER BY o.created_at DESC, o.id DESC LIMIT 20;
EXPLAIN ANALYZE SELECT o.* FROM orders o
WHERE o.status = 'PENDING' ORDER BY o.created_at DESC, o.id DESC LIMIT 20;

-- Employee queue, default multiple statuses.
EXPLAIN ANALYZE SELECT o.* FROM orders o IGNORE INDEX (ix_orders_status_created_id, ix_orders_user_created)
WHERE o.status IN ('PENDING', 'CONFIRMED', 'PROCESSING', 'SHIPPING')
ORDER BY o.created_at DESC, o.id DESC LIMIT 20;
EXPLAIN ANALYZE SELECT o.* FROM orders o
WHERE o.status IN ('PENDING', 'CONFIRMED', 'PROCESSING', 'SHIPPING')
ORDER BY o.created_at DESC, o.id DESC LIMIT 20;

-- Customer order history.
EXPLAIN ANALYZE SELECT o.* FROM orders o IGNORE INDEX (ix_orders_status_created_id, ix_orders_user_created)
WHERE o.user_id = 10001 ORDER BY o.created_at DESC, o.id DESC LIMIT 20;
EXPLAIN ANALYZE SELECT o.* FROM orders o
WHERE o.user_id = 10001 ORDER BY o.created_at DESC, o.id DESC LIMIT 20;
