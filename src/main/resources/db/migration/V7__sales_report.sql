CREATE TABLE IF NOT EXISTS sales_report_orders (
    order_id BIGINT NOT NULL,
    sale_date DATE NOT NULL,
    units_sold BIGINT NOT NULL,
    completed_order_value DECIMAL(32,2) NOT NULL,
    PRIMARY KEY (order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_ci;

CREATE TABLE IF NOT EXISTS sales_report_daily (
    sale_date DATE NOT NULL,
    completed_orders BIGINT NOT NULL,
    units_sold BIGINT NOT NULL,
    completed_order_value DECIMAL(32,2) NOT NULL,
    PRIMARY KEY (sale_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_ci;

-- Run with backend writers and report consumers stopped.
-- Rebuild from committed orders so existing rows and later message redelivery are counted once.
START TRANSACTION;

DELETE FROM sales_report_orders;
INSERT INTO sales_report_orders (order_id, sale_date, units_sold, completed_order_value)
SELECT o.id, DATE(o.completed_at), SUM(i.quantity), SUM(i.unit_price * i.quantity)
FROM orders o
JOIN order_items i ON i.order_id = o.id
WHERE o.status = 'COMPLETED' AND o.completed_at IS NOT NULL
GROUP BY o.id, o.completed_at;

DELETE FROM sales_report_daily;
INSERT INTO sales_report_daily (sale_date, completed_orders, units_sold, completed_order_value)
SELECT sale_date, COUNT(*), SUM(units_sold), SUM(completed_order_value)
FROM sales_report_orders
GROUP BY sale_date;

COMMIT;
