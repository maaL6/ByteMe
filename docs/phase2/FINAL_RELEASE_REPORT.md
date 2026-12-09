# Báo cáo hoàn thiện phát hành cuối: ByteMe Phase 2

- **Dự án:** ByteMe Restaurant Ordering Backend
- **Nhánh làm việc:** `TungBeng` (trên nền baseline Pha 1 `510f6415b6af535ceec77213f0b0c7d5082123f7`, tag `p1-frozen-for-phase2`)
- **Trạng thái phát hành:** Hoàn tất đợt sửa có mục tiêu tại commit `c3f7ec2` cho quản trị món ăn, bảo mật đăng ký, ánh xạ ngoại lệ DB và sửa rollback `U2` (`123/123` Maven tests, `211/211` Docker Compose E2E; bản đóng gói tại mốc `c3f7ec2` có SHA-256 `64942E26230A88CA046AB72A88A23048D522C717B3FD9726F2EAEC948F5A4661`), tiếp nối bởi đợt tinh chỉnh clean code và biên tập tài liệu hiện hành. Số liệu Kaggle thuộc artifact `155f971` cũ và không chạy lại trên các bản đóng gói mới.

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
| **N+1 SQL Audit (`GET /api/orders`)** | Artifact `155f971` (Local & Kaggle) | **3.00 `Com_select`/req** | Local: 50 warm reqs (`Net Questions 8.00` vs 16 ở P1); Kaggle: 20 warm reqs (`Net Com_select 7.0 -> 3.0`) |
| **Kaggle Cloud Paired Benchmark (`B0` đến `B7`)** | Artifact `155f971` trên Kaggle CPU (`4 vCPU AMD EPYC 7B12`, MySQL 8.0.46) | **`COMPLETE` (thuộc artifact `155f971`)** | Không chạy lại Kaggle sau đợt sửa có mục tiêu cuối; ở mốc `155f971`: P2 `B6` `0` `5xx`, `0` `EMPTY_CART`, bảo toàn 100% tồn kho (`275`); P2 `B4` `0` lỗi |

---

## 3. Đối chiếu số liệu thực nghiệm (thuộc artifact commit `155f971`, không chạy lại sau đợt sửa cuối)

### 3.1. Kết quả Kaggle Cloud CPU (`tungbeng/byteme-phase-2-benchmark`, v1 ở `155f971`)

- **Nguồn dữ liệu:** [`kaggle/results/phase2-final-kaggle/kaggle_benchmark_summary.json`](../../kaggle/results/phase2-final-kaggle/kaggle_benchmark_summary.json) & [`kaggle_environment_manifest.json`](../../kaggle/results/phase2-final-kaggle/kaggle_environment_manifest.json).
- **Artifact đối chứng ở mốc `155f971` (không phải JAR mới sau đợt sửa cuối):** `application-phase1.jar` (`14ee56eadd1b0dcfb799ae2468d97618fb5184800c61f60097096093ba7141d3`) vs `application-phase2.jar` (`2ac410953e9cde7c0236d9a14b28edb6cdd29abed64929582e19c05ba40993c0`); `b4_cart.js` cố định 17 món `ACTIVE`.

| Kịch bản | P1 RPS | P2 RPS | P1 P95 (ms) | P2 P95 (ms) | P1 P99 (ms) | P2 P99 (ms) | P1 Fail % | P2 Fail % | Kết quả đối chứng |
| :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :--- |
| **B0** Historical Loop | 138.52 | 138.30 | 6,235.48 | 6,186.77 | 7,672.54 | 7,592.77 | 0.00% | 0.00% | Bão hòa BCrypt 500 VUs trên 4 vCPU |
| **B1** Menu Read | 1,488.72 | 1,407.51 | 102.24 | 113.55 | 159.91 | 192.71 | 0.00% | 0.00% | 300 VUs trên 4 vCPU vượt nhẹ ngưỡng `100ms`, 0 lỗi |
| **B2** Search Read | 1,448.72 | 1,420.40 | 45.71 | 49.91 | 70.51 | 73.33 | 0.00% | 0.00% | Đạt ngưỡng k6 (`p95 < 150ms`, thực đạt `49.91ms`) |
| **B3** Auth Token | 29.33 | 29.28 | 421.03 | 421.71 | 460.96 | 474.88 | 0.00% | 0.00% | Trần CPU cứng của BCrypt cost=10 |
| **B4** Cart Ops | 625.71 | 274.23 | 55.02 | 397.10 | 74.03 | 470.90 | 0.01% | **0.00%** | P1 dính `3` lỗi `Duplicate entry`; P2 `0` lỗi (`checks 100%`), P95 tăng do lock neo 3 tài khoản |
| **B5** Order List | 626.73 | **657.11** | 67.65 | **54.58** | 94.66 | **83.23** | 0.00% | 0.00% | Cải thiện RPS +4.8%, P95 -19.3%, P99 -12.1% |
| **B6** Checkout Race | 154.69 | 118.24 | 28.14 | 70.94 | 34.95 | 89.97 | 47.89% | 47.18% | P1: `7` lỗi `5xx` (xung đột khóa lạc quan Hibernate chưa ánh xạ), oversell `+8` suất (`283/275`); P2: `0` `5xx`, `0` `EMPTY_CART`, bảo toàn 100% |
| **B7** Mixed Workload | 514.91 | 504.10 | 347.55 | 424.33 | 1,708.81 | 1,632.43 | 0.00% | 0.00% | Đạt ngưỡng k6 (`checks 100%`, `45,510` reqs) |

*(Lưu ý đánh giá ngưỡng: trạng thái `KernelWorkerStatus.COMPLETE` trên Kaggle xác nhận toàn bộ thực nghiệm hoàn tất, không đồng nghĩa mọi ngưỡng độ trễ k6 đều đạt; trên hạ tầng dùng chung 4 vCPU, `B0`, `B1` và `B4` vượt ngưỡng `http_req_duration` do bão hòa BCrypt hoặc tranh chấp khóa dòng `users` trên 3 tài khoản.)*

Chi tiết và biểu đồ xem tại [`kaggle/results/phase2-final-kaggle/README.md`](../../kaggle/results/phase2-final-kaggle/README.md).

### 3.2. Kết quả Local Benchmark (`docs/phase2/benchmarks-local/all_results.json`)

Trên máy Windows + `byteme-bench-mysql`, Pha 2 đạt thông lượng cao hơn cho các kịch bản đọc (`B1`: `1,984.77` RPS, `P95 = 52.71 ms`; `B2`: `1,607.73` RPS, `P95 = 17.10 ms`; `B5`: `744.58` RPS, `P95 = 16.75 ms`; `B7`: `1,256.27` RPS, `P95 = 80.95 ms`, 0% lỗi). Trong phiên B6 Conservation Audit riêng sau `reset-db.sql`, Pha 2 xử lý `6,325` request với `166` đơn `201`, `2,992` `409`, `3` `400 EMPTY_CART`, `0` `5xx` và bảo toàn chính xác `275` suất tồn kho (`total_orders = 174`, `neg_stock_count = 0`).

### 3.3. Đánh đổi kiến trúc đã chấp nhận có chủ đích

1. **Xếp hàng trên `B4` khi ít tài khoản chịu nhiều luồng song song:** Khi 100 VUs cùng chia sẻ 3 tài khoản khách hàng, `UserRepository.lockIdForUpdate` buộc các giao dịch ghi giỏ trên cùng tài khoản tuần tự hóa dưới `REPEATABLE READ`, đẩy `P95` `B4` từ `55.02 ms -> 397.10 ms` (Kaggle) và `18.29 ms -> 133.51 ms` (Local) để đổi lấy `0` lost update và `0` lỗi trùng `uq_cart_items_cart_food`. Trong sản xuất với nhiều tài khoản phân tán, các khóa theo `userId` không xung đột chéo.
2. **Bảo toàn khóa trong `B6`:** `Innodb_row_lock` trên Kaggle tăng từ `453 waits / 5,404 ms` (P1) lên `3,290 waits / 83,442 ms` (P2), nhưng thông lượng chốt đơn thành công thực chất không giảm (`3.278/s` vs `3.283/s`, cùng `133` đơn) trong khi loại bỏ toàn bộ `7` lỗi `5xx` và `+8` suất bán lố.
3. **Bảo mật mật khẩu (`BCrypt cost=10`):** Giữ nguyên cost factor 10 tạo trần ~63 RPS (Local) và ~29 RPS (4 vCPU Kaggle) ở `B3`, là giới hạn vật lý mong muốn để bảo vệ mật khẩu.
4. **Giới hạn còn lại ngoài phạm vi đợt sửa cuối:** Chưa triển khai `Idempotency-Key` (`DEFERRED`), chưa tối ưu hóa tranh chấp `B4` trên khóa neo `users`, chưa thêm chỉ mục thứ cấp `V3`, giữ nguyên cơ chế chuyển trạng thái đơn giữa cancel và confirm cùng lúc trả `409`, và rate limiter đăng ký/đăng nhập lưu trong bộ nhớ đơn node không tin cậy `X-Forwarded-For`.

---

## 4. Vệ sinh kho mã nguồn và danh sách tệp thay đổi

### Tệp thuộc phạm vi cập nhật
- **Mã nguồn & cấu hình Pha 2:** `pom.xml`, `README.md`, `src/main/java/org/example/**`, `src/main/resources/{application.yml,static/openapi.yaml,db/migration/*}`, `src/test/java/org/example/**`.
- **Script hỗ trợ:** `scripts/prepare-kaggle-dataset.py`, `scripts/measure_n_plus_one.py`, `scripts/run-benchmarks.py`, `scripts/test-endpoints.py`.
- **Kaggle script & kết quả tham chiếu (mốc `155f971`):** `kaggle/script/**`, `kaggle/results/phase2-final-kaggle/**`.
- **Tài liệu kỹ thuật Pha 2:** `docs/phase2/README.md`, `docs/phase2/adr/*`, `docs/phase2/migrations/U2__phase2_rollback_manual.sql`, `docs/phase2/benchmarks-local/*`, và các báo cáo tổng kết trong `docs/phase2/`.

### Tệp không đưa vào commit
- Thư mục `.local/`, `kaggle/dataset/`, `target/`, `.venv/`, tệp `*.jar`, `*.pem` và `__pycache__/`.

### Lệnh kiểm tra trước khi commit
```sh
git status --short
git diff --stat
```
