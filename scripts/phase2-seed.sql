SET NAMES utf8mb4;
SET time_zone = '+00:00';
START TRANSACTION;

CREATE TEMPORARY TABLE benchmark_numbers (n INT PRIMARY KEY);
INSERT INTO benchmark_numbers
WITH RECURSIVE digit(n) AS (SELECT 0 UNION ALL SELECT n + 1 FROM digit WHERE n < 9)
SELECT 1 + a.n + 10*b.n + 100*c.n + 1000*d.n + 10000*e.n
FROM digit a CROSS JOIN digit b CROSS JOIN digit c CROSS JOIN digit d CROSS JOIN digit e;

-- Synthetic accounts share the demo BCrypt hash in src/main/resources/db/seed.sql.
INSERT INTO users (id, full_name, email, phone, password_hash, role)
SELECT n, CONCAT('Benchmark ', n), CONCAT('bench', n, '@byteme.example'),
       CONCAT('099', LPAD(n, 7, '0')),
       '$2b$10$G62Lilvg88zuj9uaBhyVS.6353AW89LP/D3PEnYridbRObApk.MfW',
       IF(n = 257, 'EMPLOYEE', 'CUSTOMER')
FROM benchmark_numbers WHERE n <= 257 ORDER BY n;

INSERT INTO categories (id, name)
SELECT n, CONCAT('Benchmark category ', n) FROM benchmark_numbers WHERE n <= 20 ORDER BY n;

INSERT INTO foods (id, category_id, name, description, price, stock_quantity, status)
SELECT n, 1 + MOD(n, 20),
       CONCAT(IF(MOD(n, 53) = 0, 'Noodle ', 'Rice '), LPAD(n, 5, '0')),
       'Synthetic menu item', 20000, IF(n = 1, 8, 100000),
       IF(n > 2 AND MOD(n, 17) = 0, 'INACTIVE', 'ACTIVE')
FROM benchmark_numbers WHERE n <= 5000 ORDER BY n;

INSERT INTO carts (id, user_id)
SELECT n, n FROM benchmark_numbers WHERE n <= 256 ORDER BY n;

INSERT INTO orders (id, user_id, status, order_type, table_number, payment_method, created_at, updated_at)
SELECT n, 1 + MOD(n, 256),
       ELT(1 + MOD(n, 5), 'PENDING', 'CONFIRMED', 'PROCESSING', 'COMPLETED', 'CANCELLED'),
       'DINE_IN', 'B01', 'CASH',
       TIMESTAMP('2026-01-01 00:00:00') + INTERVAL n SECOND,
       TIMESTAMP('2026-01-01 00:00:00') + INTERVAL n SECOND
FROM benchmark_numbers WHERE n <= 80000 ORDER BY n;

INSERT INTO order_items (order_id, food_id, food_name, unit_price, quantity)
SELECT o.id, f.id, f.name, f.price, 1
FROM orders o CROSS JOIN (SELECT 0 AS offset_n UNION ALL SELECT 1) offsets
JOIN foods f ON f.id = 3 + MOD(o.id + offsets.offset_n, 4998)
ORDER BY o.id, f.id;

DROP TEMPORARY TABLE benchmark_numbers;
COMMIT;
