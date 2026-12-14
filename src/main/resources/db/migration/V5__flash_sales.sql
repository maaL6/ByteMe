CREATE TABLE IF NOT EXISTS flash_sales (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    food_id BIGINT NOT NULL,
    sale_price DECIMAL(15,2) NOT NULL,
    quota INT NOT NULL,
    remaining INT NOT NULL,
    starts_at DATETIME(6) NOT NULL,
    ends_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY ix_flash_sale_window (ends_at, starts_at),
    CONSTRAINT fk_flash_sale_food FOREIGN KEY (food_id) REFERENCES foods (id),
    CONSTRAINT ck_flash_sale_quota CHECK (quota > 0 AND remaining BETWEEN 0 AND quota),
    CONSTRAINT ck_flash_sale_price CHECK (sale_price > 0),
    CONSTRAINT ck_flash_sale_window CHECK (starts_at < ends_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_ci;

CREATE TABLE IF NOT EXISTS flash_sale_order_requests (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    sale_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id BIGINT NOT NULL,
    idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    fulfillment JSON NOT NULL,
    received_at DATETIME(6) NOT NULL,
    status VARCHAR(16) NOT NULL,
    order_id BIGINT NULL,
    rejection_code VARCHAR(32) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_flash_sale_request (sale_id, user_id, idempotency_key),
    UNIQUE KEY uq_flash_request_order (order_id),
    CONSTRAINT fk_flash_request_sale FOREIGN KEY (sale_id) REFERENCES flash_sales (id),
    CONSTRAINT fk_flash_request_buyer FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_flash_request_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT ck_flash_request_status CHECK (
        (status = 'PENDING' AND order_id IS NULL AND rejection_code IS NULL)
        OR (status = 'SUCCEEDED' AND order_id IS NOT NULL AND rejection_code IS NULL)
        OR (status = 'REJECTED' AND order_id IS NULL AND rejection_code IS NOT NULL)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_ci;

CREATE TABLE IF NOT EXISTS flash_sale_outbox (
    sequence_id BIGINT NOT NULL AUTO_INCREMENT,
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (sequence_id),
    UNIQUE KEY uq_flash_outbox_request (request_id),
    CONSTRAINT fk_flash_outbox_request FOREIGN KEY (request_id) REFERENCES flash_sale_order_requests (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_ci;
