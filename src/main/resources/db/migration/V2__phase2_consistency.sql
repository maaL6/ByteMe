-- ByteMe Phase 2 — Nhất quán luồng ghi (Người 3).
-- Chạy trên cơ sở dữ liệu đã khởi tạo bởi db/schema.sql (phase 1).
-- Cột version cho @Version trên Food (phát hiện lost update khi admin sửa món đồng thời checkout).
ALTER TABLE `foods`
    ADD COLUMN `version` INT NOT NULL DEFAULT 0 COMMENT 'Optimistic lock version'
    AFTER `status`;