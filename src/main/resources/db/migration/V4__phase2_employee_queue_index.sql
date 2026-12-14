-- Apply once to an existing ByteMe database. Fresh databases use db/schema.sql.
ALTER TABLE `orders`
    ADD INDEX `ix_orders_queue_created` (`created_at`, `id`, `status`, `order_type`),
    ADD INDEX `ix_orders_status_type` (`status`, `order_type`);
