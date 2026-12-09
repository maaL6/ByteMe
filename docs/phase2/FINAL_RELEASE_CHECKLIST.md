# Checklist nghiệm thu phát hành Pha 2: ByteMe Backend

- **Nhánh:** `TungBeng`
- **Mốc đối chứng Pha 1:** Commit `510f6415b6af535ceec77213f0b0c7d5082123f7` (tag `p1-frozen-for-phase2`)
**Trạng thái:** Đạt toàn bộ hạng mục kiểm tra có mục tiêu, sẵn sàng để người dùng rà soát.

---

## 1. Kiến trúc, mã nguồn & vệ sinh code

- [x] Bảo toàn ranh giới kiến trúc phân tầng `Package-by-Layer`: `ArchitectureTest` (**5/5 PASS**, ArchUnit 1.4.1).
- [x] Giữ nguyên hợp đồng 18 API (`UC01` đến `UC18`) và cập nhật [`src/main/resources/static/openapi.yaml`](../../src/main/resources/static/openapi.yaml), gồm quyền `ADMIN` đọc món `INACTIVE`, precondition thống nhất cho `PUT /api/foods/{id}`, `ETag`/`If-Match` cho `DELETE /api/foods/{id}`, rate limit đăng ký và giới hạn kích thước body Auth (`413`).
- [x] Khóa neo `users` (`UserRepository.lockIdForUpdate`), atomic stock SQL + `@Version`, `PersistenceContextSync.refreshIfManaged`, thứ tự `foodId ASC`, conditional order transition (`OrderRepositoryImpl` + `OrderDto.withTransition`).
- [x] Two-Stage Fetching trên `OrderRepository.findPage` ($O(1) \le 3$ truy vấn SQL, 0 cảnh báo `HHH000104`), chỉ mục composite & 5 ràng buộc `CHECK` trong `V2`.
- [x] Chuẩn hóa `GlobalErrors`, `MySqlAccountRepository`, `AuthJsonAdvice` và `LoginRateLimiter`/`LoginIpFilter`: phân biệt mã lỗi SQL `22xxx` (`400`), `UNIQUE`/`FK`/`CHECK 3819` (`409`), `1213`/`1205` (`409`), lỗi nội bộ (`500`), giới hạn body `16384` byte (`413`), rate limit đăng ký độc lập (`30/900s`, `429` kèm `Retry-After`) và gắn `X-Correlation-Id`.
- [x] Giữ nguyên các tệp đối chứng baseline [`src/test/java/org/example/Phase1ConcurrencyProbe.java`](../../src/test/java/org/example/Phase1ConcurrencyProbe.java) và [`docs/Project KTPM.md`](<../Project KTPM.md>), [`docs/architecture-single-restaurant.md`](../architecture-single-restaurant.md), [`docs/database-design.md`](../database-design.md).
- [x] Kiểm tra `git diff --check` đạt `exit 0`.

## 2. Database Migration & Hợp đồng CSDL

- [x] Flyway bật với `baseline-on-migrate: true`, `baseline-version: 1`, `validate-on-migrate: true` kết hợp `spring.jpa.hibernate.ddl-auto: validate` (giữ nguyên cấu hình HikariCP mặc định `10` trong `application.yml`, chỉ tăng lên `50` ở biến môi trường khi chạy benchmark Kaggle).
- [x] `Phase1BaselineValidator` kiểm tra 7 bảng, cột bắt buộc, chưa có `version` và dữ liệu sạch trước khi baseline.
- [x] Đã kiểm chứng cả nhánh fresh DB (`V1 -> V2`), nâng cấp từ `schema.sql` + `seed.sql` và rollback thủ công `U2` trên MySQL 8.4 cô lập trong `DatabaseMigrationAndQueryTests` (**7/7 PASS**), bảo toàn khóa ngoại `fk_orders_user` và migrate lại `V2` thành công.
- [x] Kịch bản rollback thủ công V2 đã sửa lỗi `ERROR 1553` tại [`docs/phase2/migrations/U2__phase2_rollback_manual.sql`](migrations/U2__phase2_rollback_manual.sql).

## 3. Kiểm thử tự động & Docker Compose End-to-End

- [x] **Maven Test Suite (`mvn -B test`):** **123/123 PASS** trên **14** test classes (0 failures, 0 errors, 0 skipped), gồm `ConcurrencyCorrectnessTests` `C01` đến `C13` (**13/13**), `DatabaseMigrationAndQueryTests` (**7/7**), `OrderIntegrationTest` (**14/14**), `AuthIntegrationTest` (**10/10**), `DatabaseDesignTests` (**10/10**), `ArchitectureTest` (**5/5**).
- [x] **Packaging (`mvn -B -DskipTests package`):** Đóng gói `target/application.jar` thành công (mốc commit `c3f7ec2` có `SHA-256 = 64942E26230A88CA046AB72A88A23048D522C717B3FD9726F2EAEC948F5A4661`; bản đóng gói sau đợt làm sạch mã nguồn và gỡ phụ thuộc `jjwt` dư thừa có `SHA-256 = 99954A7166DA922303AF8730F484C5B10D2191BE5646B3185FD5CE516B9507CE`).
- [x] **Docker Compose E2E (`scripts/test-endpoints.py`):** **211/211 PASS** trên stack cô lập `18081` / `13306` (`failed = 0`, `cleanupVerified = True`, `fatal = None`), kiểm tra đầy đủ quyền đọc `INACTIVE` của `ADMIN`, `PUT` metadata bắt precondition và `DELETE` trả `ETag`.
- [x] **Reset Harness (`scripts/test_reset_database.py`):** **7/7 OK** (kiểm chứng các chốt an toàn của `scripts/reset-database.py`).

## 4. Kaggle Cloud Benchmark đối chứng (artifact `155f971`, không chạy lại sau đợt sửa cuối)

- [x] Dataset riêng tư `tungbeng/byteme-phase2-benchmark-dataset` (v1) và Notebook `tungbeng/byteme-phase-2-benchmark` (v1, CPU `4 vCPU AMD EPYC 7B12`, Ubuntu 24.04.5, MySQL 8.0.46, OpenJDK 21, k6 v0.56.0) ghi nhận kết quả tại thời điểm commit `155f971`.
- [x] Pha 2 ở `155f971` chứng minh: `0` `5xx` và `0` `400 EMPTY_CART`, bảo toàn 100% tồn kho (`275` suất món `14..18`, trái ngược Pha 1 dính `7` lỗi `5xx` từ xung đột khóa lạc quan chưa ánh xạ và bán lố `+8` suất), `0` lỗi trong `B4` (trái ngược Pha 1 dính `3` lỗi `Duplicate entry`), và giảm SQL `GET /api/orders` (`7.0 -> 3.0 Net Com_select`/req).
- [x] Ghi nhận trung thực: `B4` suy giảm thông lượng/độ trễ có chủ đích (`P95 = 397.10 ms > 300 ms` trên Kaggle; `133.51 ms` ở Local) do lock neo `users`; trạng thái `COMPLETE` không đồng nghĩa mọi ngưỡng hiệu năng k6 đều đạt; `Idempotency-Key` giữ ở trạng thái `DEFERRED`.

## 5. Tài liệu, bảo mật & vệ sinh Git trước bàn giao

- [x] Đồng bộ [`README.md`](../../README.md), [`openapi.yaml`](../../src/main/resources/static/openapi.yaml), ADR và báo cáo Pha 2 trong phạm vi đợt sửa có mục tiêu.
- [x] Quét bảo mật: không có JWT token thật, khóa RSA `.pem`, mật khẩu DB hay thông tin nhạy cảm rò rỉ trong tài liệu hoặc mã nguồn.
- [x] Vệ sinh kho mã nguồn trước bàn giao: loại trừ các thư mục ghi chú cục bộ không theo dõi, `.local/`, `kaggle/dataset/`, `*.jar`, `target/`, `__pycache__/` khỏi phạm vi commit.
