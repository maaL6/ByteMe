# Báo cáo hoàn thiện phát hành cuối: ByteMe Phase 2

- **Dự án:** ByteMe Restaurant Ordering Backend
- **Nhánh làm việc:** `TungBeng` (trên nền baseline Pha 1 `510f6415b6af535ceec77213f0b0c7d5082123f7`, tag `p1-frozen-for-phase2`)
- **Trạng thái phát hành:** Hoàn tất đợt sửa có mục tiêu tại commit `c3f7ec2` cho quản trị món ăn, bảo mật đăng ký, ánh xạ ngoại lệ DB và sửa rollback `U2` (`123/123` Maven tests, `211/211` Docker Compose E2E; bản đóng gói tại mốc `c3f7ec2` có SHA-256 `64942E26230A88CA046AB72A88A23048D522C717B3FD9726F2EAEC948F5A4661`), tiếp nối bởi đợt tinh chỉnh clean code và biên tập tài liệu hiện hành. Phần đo tải dùng [đối chứng Kaggle ngày 09/12/2026](../../kaggle/results/phase2-final-kaggle/README.md).

---

## 1. Tóm tắt thay đổi kỹ thuật Pha 2

Giai đoạn 2 giữ nguyên 18 endpoint (`UC01` đến `UC18`) và kiến trúc phân tầng của Pha 1, đồng thời giải quyết các lỗ hổng đồng thời, quản trị nâng cấp CSDL, bảo mật đăng ký và truy vấn đọc:

1. **Kiểm soát đồng thời & Đồ thị khóa không chu trình (`ADR-001`):**
   - **Khóa neo người dùng (`User Row Lock Anchor`):** `UserRepository.lockIdForUpdate` (`SELECT ... FOR UPDATE` trên `users`) chạy đầu giao dịch ghi trong `CartService` và `OrderService.create()`, tuần tự hóa các thao tác cùng tài khoản dưới `REPEATABLE READ` và ngăn trùng `uq_carts_user` khi tạo giỏ lần đầu.
   - **Tồn kho nguyên tử & Đồng bộ L1 chọn lọc:** `FoodRepositoryImpl` (`decrementStockAtomic`, `incrementStockAtomic`) kết hợp `@Version` trên `Food` và `PersistenceContextSync.refreshIfManaged` (tránh `em.clear()` làm mất trạng thái `Cart`/`Order`/`User`). Khi trừ kho trả về `0`, `FoodService.reserveStock()` gọi `findByIdForUpdate` để chẩn đoán chính xác `409 FOOD_UNAVAILABLE` khi Admin vừa ngừng bán món song song với checkout.
   - **Thứ tự khóa & Chuyển trạng thái đơn:** Sắp xếp món theo `foodId ASC` khi trừ và hoàn kho (giữ nguyên thứ tự giỏ hàng trong `OrderDto.items`); `OrderRepositoryImpl` (`cancelOrderAtomic`, `confirmOrderAtomic`, `advanceStatusAtomic`) ràng buộc trạng thái và `version` nguyên tử, dựng response qua `OrderDto.withTransition(...)` và chỉ gọi hoàn kho khi `affectedRows == 1`.
2. **Hợp đồng `ETag` / `If-Match` cho Quản trị Thực đơn (`ADR-002`):**
   - `GET /api/foods/{id}` giữ `404 FOOD_NOT_FOUND` với món `INACTIVE` cho ẩn danh, `CUSTOMER` và `EMPLOYEE`, đồng thời cho phép `ADMIN` có Bearer JWT hợp lệ đọc món `INACTIVE` cùng `version` và `ETag` để nhập kho và mở bán lại.
   - Mọi request `PUT /api/foods/{id}` (kể cả khi chỉ sửa metadata và bỏ qua `stockQuantity`) đều bắt buộc gửi `If-Match` hoặc `expectedVersion` (`428` nếu thiếu, `409 CONCURRENCY_CONFLICT` nếu lệch), chặn ghi đè metadata cũ giữa hai Admin và ngăn `PUT` cũ phục sinh món đã `DELETE`. `DELETE /api/foods/{id}` trả `ETag` trên `204` và hỗ trợ `If-Match` tùy chọn.
3. **Flyway Migration, Rollback `U2` & Two-Stage Fetching (`ADR-003`):**
   - `Phase1BaselineValidator` kiểm tra đúng 7 bảng Pha 1, cột bắt buộc, chưa có `version` và không có dữ liệu bẩn trước khi Flyway baseline `V1__init_baseline_schema.sql` và chạy `V2__phase2_concurrency_and_constraints.sql` (3 cột `version`, 5 ràng buộc `CHECK`, 3 composite index) cùng `ddl-auto: validate`. `seed.sql` giữ tách riêng.
   - Kịch bản `docs/phase2/migrations/U2__phase2_rollback_manual.sql` được sửa lỗi `ERROR 1553` bằng cách tạo lại chỉ mục `fk_orders_user` trên `orders(user_id)` trước khi xóa `idx_orders_user_status_created`, giữ nguyên khóa ngoại `fk_orders_user` và nêu rõ giới hạn DDL implicit commit của MySQL 8.4.
   - `OrderRepository.findPage` (`findPageIds` -> `findAllWithItemsByIds`) loại bỏ N+1 query và cảnh báo `HHH000104`, giữ cố định <= 3 câu SQL cho trang không rỗng (<= 2 câu cho trang rỗng).
4. **Bảo mật đăng ký, chuẩn hóa ngoại lệ, truy vết và phạm vi (`ADR-004`):**
   - `LoginIpFilter` và `LoginRateLimiter` giới hạn tốc độ đăng ký `POST /api/auth/register` theo IP nguồn (`30` req/900s -> `429 REGISTER_RATE_LIMITED` kèm `Retry-After`) trong bảng đếm riêng biệt, tự dọn mục hết hạn trước khi thay thế mục cũ nhất để tránh khóa toàn cục.
   - `AuthJsonAdvice.beforeBodyRead` giới hạn đọc luồng thân JSON Auth ở mức mặc định `16384` byte (`413 PAYLOAD_TOO_LARGE`) thay cho `readAllBytes()`, vẫn bảo toàn strict Jackson deserialization.
   - `GlobalErrors` và `MySqlAccountRepository` phân biệt lỗi vượt độ dài/phạm vi (`1406`/`1264`/`1690`/`22xxx` -> `400 VALIDATION_ERROR`), vi phạm ràng buộc (`1062`/`1451`/`1452`/`3819` -> `409 CONFLICT`), tranh chấp khóa (`1213`/`1205` -> `409 CONCURRENT_UPDATE`), lỗi hệ thống (`500 INTERNAL_ERROR`), đồng thời gắn `X-Correlation-Id` và không lộ SQL thô/PII/secret.
   - Giữ `Idempotency-Key` (`IMP-13`) ở trạng thái `DEFERRED`. Runtime trong `application.yml` giữ mặc định Spring Boot (HikariCP `maximum-pool-size = 10`, Tomcat max `200`, BCrypt cost `10`); giá trị HikariCP `50` chỉ áp dụng trong biến môi trường chạy benchmark Kaggle.

---

## 2. Tổng hợp bằng chứng kiểm thử và xác minh

| Hạng mục kiểm thử | Môi trường | Kết quả | Chi tiết chính |
| :--- | :--- | :--- | :--- |
| **Maven Test Suite (`mvn -B test`)** | Windows + Docker MySQL 8.4 (Testcontainers) | **123/123 PASS** | 14 lớp test (`ArchitectureTest` 5/5, `DatabaseMigrationAndQueryTests` 7/7 gồm rollback `U2`, `ConcurrencyCorrectnessTests` `C01` đến `C13` 13/13, `OrderIntegrationTest` 14/14, `DatabaseDesignTests` 10/10, `AuthIntegrationTest` 10/10, và các unit/WebMvc test) |
| **Packaging JAR (`mvn -B -DskipTests package`)** | Windows JDK 21.0.10 | **BUILD SUCCESS** | Mốc commit `c3f7ec2`: SHA-256 `64942E26230A88CA046AB72A88A23048D522C717B3FD9726F2EAEC948F5A4661`; sau đợt tinh chỉnh clean code và gỡ `jjwt` dư thừa: SHA-256 `99954A7166DA922303AF8730F484C5B10D2191BE5646B3185FD5CE516B9507CE` |
| **Docker Compose E2E (`scripts/test-endpoints.py`)** | Compose cô lập (`18081` / `13306`) + MySQL 8.4 | **211/211 PASS** (`failed=0`, `cleanupVerified=True`, `fatal=None`) | Xác minh đầy đủ `ADMIN` đọc/mở bán lại món `INACTIVE`, `PUT` metadata bắt precondition, `DELETE` trả `ETag`, và toàn bộ 18 endpoint |
| **Reset Harness (`scripts/test_reset_database.py`)** | Windows Python 3 | **7/7 OK** | Xác minh cơ chế an toàn của `scripts/reset-database.py` (mặc định dry-run, khóa bảo vệ CSDL dùng chung `starter`/`byteme`, ẩn mật khẩu) |
| **Đo SQL B5** | Local (`155f971`) và Kaggle ngày 09/12/2026 | Pha 2 có 3 SELECT/request | `Questions`/request giảm từ 16 xuống 8 ở local và từ 12 xuống 8 trên Kaggle. |
| **Đối chứng B0–B7** | Kaggle CPU Intel Xeon, MySQL 8.0.46 | Pha 2 đạt 4/7 kịch bản có ngưỡng | B0, B1, B4 vượt ngưỡng độ trễ. B6 không đặt ngưỡng và được đối soát riêng. |

---

## 3. Kết quả thực nghiệm

### 3.1. Kaggle CPU ngày 09/12/2026

Bảng ghi **Pha 1 → Pha 2** từ [đối chứng Kaggle ngày 09/12/2026](../../kaggle/results/phase2-final-kaggle/README.md). Xem [manifest và SHA-256 hai JAR](../../kaggle/results/phase2-final-kaggle/kaggle_environment_manifest.json) và [dữ liệu gốc](../../kaggle/results/phase2-final-kaggle/kaggle_benchmark_summary.json).

| Kịch bản | RPS | P95 (ms) | P99 (ms) | Mã thoát k6 |
|---|---:|---:|---:|---:|
| B0 · Tải lịch sử | 99.50 → 98.08 | 8677.39 → 9075.08 | 10551.75 → 10619.13 | 99 → 99 |
| B1 · Thực đơn | 1110.98 → 897.96 | 168.27 → 229.24 | 295.30 → 391.74 | 99 → 99 |
| B2 · Tìm kiếm | 1175.53 → 1062.41 | 86.64 → 114.20 | 118.40 → 152.43 | 0 → 0 |
| B3 · Đăng nhập | 21.80 → 21.72 | 597.80 → 610.18 | 640.76 → 672.23 | 0 → 0 |
| B4 · Giỏ hàng | 479.64 → 188.47 | 102.84 → 623.75 | 137.76 → 738.10 | 0 → 99 |
| B5 · Danh sách đơn | 487.34 → 515.56 | 118.22 → 101.16 | 150.18 → 131.41 | 0 → 0 |
| B6 · Đặt đơn | 142.90 → 99.66 | 37.54 → 99.16 | 49.41 → 125.57 | 0 → 0 |
| B7 · Tải hỗn hợp | 382.03 → 369.60 | 486.48 → 715.81 | 2607.03 → 2312.39 | 99 → 0 |

Mã thoát 99 xuất hiện khi k6 ghi nhận ngưỡng bị vượt. B7 Pha 1 vượt ngưỡng P99 (2,500 ms), Pha 2 đạt cả P95 và P99. B3 chỉ kiểm tra ngưỡng tỷ lệ lỗi. B6 có mã 0 ở cả hai pha dù kết quả kiểm toán kho khác nhau.

### 3.2. Kết quả Local Benchmark (`docs/phase2/benchmarks-local/all_results.json`)

Trên máy Windows + `byteme-bench-mysql`, Pha 2 đạt thông lượng cao hơn cho các kịch bản đọc (`B1`: `1,984.77` RPS, `P95 = 52.71 ms`; `B2`: `1,607.73` RPS, `P95 = 17.10 ms`; `B5`: `744.58` RPS, `P95 = 16.75 ms`; `B7`: `1,256.27` RPS, `P95 = 80.95 ms`, 0% lỗi). Trong phiên B6 Conservation Audit riêng sau `reset-db.sql`, Pha 2 xử lý `6,325` request với `166` đơn `201`, `2,992` `409`, `3` `400 EMPTY_CART`, `0` `5xx` và bảo toàn chính xác `275` suất tồn kho (`total_orders = 174`, `neg_stock_count = 0`).

### 3.3. Đánh đổi kiến trúc đã chấp nhận có chủ đích

1. **Giỏ hàng B4.** Khi tối đa 100 VU dùng chung 3 tài khoản, P95 tăng từ 102.84 lên 623.75 ms trên Kaggle và từ 18.29 lên 133.51 ms ở local. Trên Kaggle, Pha 1 có một lần thêm món không trả 200, Pha 2 không có request lỗi. B4 chưa kiểm tra tổng số lượng cuối giỏ.
2. **Đặt đơn B6.** Pha 1 tạo 186 đơn (4.604 đơn/giây), Pha 2 tạo 156 đơn (3.851 đơn/giây). Phản hồi 5xx khi đặt đơn giảm từ 22 xuống 0 và sai lệch kho giảm từ 11 xuống 0 suất. Số lần chờ khóa dòng tăng từ 519 lên 3,181 với tổng thời gian chờ tăng từ 7,961 lên 103,378 ms.
3. **Đăng nhập B3.** Với BCrypt cost 10, Pha 2 đạt khoảng 63 RPS ở local và 21.72 RPS trên Kaggle. Cần thêm số liệu CPU và hàng đợi để xác định nguyên nhân giới hạn thông lượng.
4. **Giới hạn còn lại ngoài phạm vi đợt sửa cuối:** Chưa triển khai `Idempotency-Key` (`DEFERRED`), chưa tối ưu hóa tranh chấp `B4` trên khóa neo `users`, chưa thêm chỉ mục thứ cấp `V3`, giữ nguyên cơ chế chuyển trạng thái đơn giữa cancel và confirm cùng lúc trả `409`, và rate limiter đăng ký/đăng nhập lưu trong bộ nhớ đơn node không tin cậy `X-Forwarded-For`.

---

## 4. Vệ sinh kho mã nguồn và danh sách tệp thay đổi

### Tệp thuộc phạm vi cập nhật
- **Mã nguồn & cấu hình Pha 2:** `pom.xml`, `README.md`, `src/main/java/org/example/**`, `src/main/resources/{application.yml,static/openapi.yaml,db/migration/*}`, `src/test/java/org/example/**`.
- **Script hỗ trợ:** `scripts/prepare-kaggle-dataset.py`, `scripts/measure_n_plus_one.py`, `scripts/run-benchmarks.py`, `scripts/test-endpoints.py`.
- **Kịch bản và dữ liệu Kaggle ngày 09/12/2026** nằm trong `kaggle/script/` và `kaggle/results/phase2-final-kaggle/`.
- **Tài liệu kỹ thuật Pha 2:** `docs/phase2/README.md`, `docs/phase2/adr/*`, `docs/phase2/migrations/U2__phase2_rollback_manual.sql`, `docs/phase2/benchmarks-local/*`, và các báo cáo tổng kết trong `docs/phase2/`.

### Tệp không đưa vào commit
- Thư mục `.local/`, `kaggle/dataset/`, `target/`, `.venv/`, tệp `*.jar`, `*.pem` và `__pycache__/`.

### Lệnh kiểm tra trước khi commit
```sh
git status --short
git diff --stat
```
