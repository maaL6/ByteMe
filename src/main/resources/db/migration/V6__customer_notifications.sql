CREATE TABLE IF NOT EXISTS order_event_outbox (
    sequence_id BIGINT NOT NULL AUTO_INCREMENT,
    event_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    routing_key VARCHAR(64) NOT NULL,
    payload JSON NOT NULL,
    PRIMARY KEY (sequence_id),
    UNIQUE KEY uq_order_event_outbox_event (event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_ci;

CREATE TABLE IF NOT EXISTS customer_notifications (
    event_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id BIGINT NOT NULL,
    payload JSON NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    read_at DATETIME(6) NULL,
    PRIMARY KEY (event_id),
    KEY ix_customer_notifications_inbox (user_id, occurred_at DESC, event_id DESC),
    CONSTRAINT fk_customer_notifications_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_ci;
