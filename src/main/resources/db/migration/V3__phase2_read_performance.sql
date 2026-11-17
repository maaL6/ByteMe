-- Apply once to an existing database after V2. Fresh databases use db/schema.sql.
ALTER TABLE `orders`
    ADD INDEX `ix_orders_status_created_id` (`status`, `created_at`, `id`),
    ADD INDEX `ix_orders_user_created` (`user_id`, `created_at`);
