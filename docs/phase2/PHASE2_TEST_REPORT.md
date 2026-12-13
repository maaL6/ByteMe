# Báo cáo kiểm thử và xác minh chất lượng Pha 2: ByteMe

- **Dự án:** ByteMe Restaurant Ordering Backend
- **Nhánh:** `TungBeng`
- **Phạm vi:** Kiểm thử đơn vị, kiểm thử kiến trúc (ArchUnit), kiểm thử tích hợp MySQL 8.4 (Testcontainers), kiểm thử đồng thời (`C01` đến `C13`), kiểm thử rollback `U2`, kiểm thử bảo mật đăng ký và xử lý ngoại lệ.
**Lưu ý môi trường:** Toàn bộ bộ kiểm thử Maven (123/123) và kịch bản Docker Compose E2E (211/211 trên cổng cô lập `18081` / `13306`, `cleanup=True`, `fatal=None`) được xác minh sau đợt sửa có mục tiêu trên Windows và Docker MySQL 8.4. Kết quả `test_reset_database.py` (7/7) và benchmark local thuộc mốc `155f971`. Mục 5.4 dùng [đối chứng Kaggle ngày 09/12/2026](../../kaggle/results/phase2-final-kaggle/README.md).

---

## 1. Tổng hợp kết quả xác minh đa tầng

| Tầng / Bộ kiểm thử | Công cụ / Lệnh thực thi | Kết quả xác minh | Ghi chú trọng tâm |
| :--- | :--- | :--- | :--- |
| **Toàn bộ Maven Test Suite** | `mvn -B test` | **123/123 PASS** (0 fail, 0 error, 0 skip) | 14 lớp test (Unit, WebMvc, ArchUnit, Testcontainers MySQL 8.4) |
| **Kiến trúc phân tầng** | `ArchitectureTest` (ArchUnit 1.4.1) | **5/5 PASS** | Xác minh `..service..` không phụ thuộc Web/JPA/JDBC và không gọi `JpaRepository.flush` |
| **Migration, Guard, CHECK, U2, EXPLAIN** | `DatabaseMigrationAndQueryTests` | **7/7 PASS** | Flyway `V1 -> V2`, `Phase1BaselineValidator`, upgrade `schema.sql`, rollback `U2` khôi phục `fk_orders_user` và migrate lại `V2`, 5 `CHECK`, Two-Stage Fetch <= 3 SQL, `EXPLAIN` |
| **Đồng thời tích cực (`C01` đến `C13`)** | `ConcurrencyCorrectnessTests` | **13/13 PASS** | Chứng minh trên MySQL 8.4 thật; gồm `ADMIN` đọc/mở bán lại món `INACTIVE` (`C12`) và chặn stale metadata/`DELETE` vs `PUT` (`C13`) |
| **Black-box API trên Docker Compose** | `python -X utf8 scripts/test-endpoints.py` | **211/211 PASS** (`0` fail, `cleanup=True`, `fatal=None`) | Xác minh `ADMIN` đọc và mở bán lại món `INACTIVE`, `DELETE` trả `ETag`, `428` cho cả metadata, `409`, checkout, hủy đơn |
| **Database Reset Harness** | `python -X utf8 scripts/test_reset_database.py` | **7/7 OK** (mốc `155f971`) | Kiểm tra reset logic `scripts/reset-db.sql` về trạng thái D0 |
| **Đo SQL N+1 trực tiếp (`GET /api/orders`)** | Local (`155f971`) và Kaggle ngày 09/12/2026 | Pha 2 có 3 SELECT và 8 `Questions`/request | Local Pha 1 có 16 `Questions`. Kaggle Pha 1 có 7 SELECT và 12 `Questions`/request. |
| **Đối soát kho B6** | Local (`155f971`) và Kaggle ngày 09/12/2026 | Pha 2 local có 166 phản hồi 201, 0 lỗi 5xx. Pha 2 Kaggle có 156 phản hồi 201, 15 phản hồi 400, 0 lỗi 5xx. | Pha 2 bảo toàn tồn kho cả 5 món ở cả hai môi trường. |

---

## 2. Chi tiết bộ kiểm thử Maven (123 tests / 14 test classes)

| STT | Lớp kiểm thử | Loại kiểm thử | Số test | Kết quả | Nội dung chính |
| :---: | :--- | :--- | :---: | :---: | :--- |
| 1 | `ArchitectureTest` | ArchUnit 1.4.1 | 5 | **5/5** | Ranh giới tầng `controller` -> `service` -> `repository`; cấm `..service..` import Web/JPA/Hibernate/SQL hoặc gọi phương thức `JpaRepository` |
| 2 | `DatabaseDesignTests` | Testcontainers MySQL 8.4 | 10 | **10/10** | Kiểm chứng thiết kế 7 bảng Pha 1 qua `db/schema.sql` + `db/seed.sql` |
| 3 | `DatabaseMigrationAndQueryTests` | Testcontainers MySQL 8.4 | 7 | **7/7** | Flyway `V1->V2`, `Phase1BaselineValidator`, upgrade `schema.sql->V2`, rollback `U2` trên DB cô lập và migrate lại `V2`, 5 `CHECK`, Two-Stage Fetch <= 3 SQL, `PersistenceContextSync`, `EXPLAIN` |
| 4 | `ConcurrencyCorrectnessTests` | Testcontainers MySQL 8.4 | 13 | **13/13** | Xác minh `C01` đến `C13` qua HTTP `TestRestTemplate` và Service trên MySQL 8.4 thật |
| 5 | `FoodServiceTest` | Unit Test (Mockito) | 13 | **13/13** | Logic CRUD món ăn, `getFoodByIdForAdmin`, `428`/`409`/`If-Match`/`expectedVersion` thống nhất cho cả metadata, `deleteFood` hỗ trợ `If-Match`, `decrementStockAtomic` & `incrementStockAtomic` |
| 6 | `OrderServiceTest` | Unit Test (Mockito) | 11 | **11/11** | Tạo đơn, quy tắc `DINE_IN`/`DELIVERY`, thứ tự trừ/hoàn kho `foodId ASC` trong khi giữ thứ tự `OrderDto.items`, state machine |
| 7 | `OrderWebTest` | `@WebMvcTest` | 11 | **11/11** | RBAC Order, validation, ánh xạ `GlobalErrors` (`OptimisticLockingFailureException`, `PessimisticLockingFailureException`, `TransactionSystemException` bọc `1213`/`1205` -> `409`, non-concurrency -> `500`), thông điệp trung lập, `X-Correlation-Id` |
| 8 | `FoodCartSecurityTest` | `@WebMvcTest` | 11 | **11/11** | RBAC Food/Cart, `ADMIN` đọc món `INACTIVE` với `ETag`, `DELETE` trả `ETag` và kiểm tra `If-Match`, validation biên cột, `428`, `409` |
| 9 | `OrderIntegrationTest` | Testcontainers MySQL 8.4 | 14 | **14/14** | Luồng end-to-end Cart -> Checkout -> Confirm/Status/Cancel với Flyway `V1/V2` |
| 10 | `AuthIntegrationTest` | Testcontainers MySQL 8.4 | 10 | **10/10** | Đăng ký, đăng nhập RS256 JWT, spam đăng ký `429`, giới hạn body `16384`/`16385` (`413`), MySQL thực tế `3819`/`1406`/`1264` |
| 11 | `AuthWebAndServiceTest` | `@WebMvcTest` + Unit | 10 | **10/10** | Giới hạn kích thước body đọc theo luồng `413`, JSON khắt khe Auth, phân loại `GlobalErrors` (`3819`, `1406`, `1264`, `1213`, `1452`, `1045`) không lộ SQL/secret |
| 12 | `AdaptersTest` | Unit Test | 2 | **2/2** | `BCryptPasswordHasher` và `LocalRsaTokenIssuer` |
| 13 | `RateLimiterTest` | Unit Test | 4 | **4/4** | `LoginRateLimiter` tách quota `loginIp`/`loginEmail`/`registerIp`, dọn bucket hết hạn và tránh khóa toàn cục khi đầy bảng |
| 14 | `LoginIpFilterTest` | Unit Test | 2 | **2/2** | `LoginIpFilter` trích xuất IP thật cho cả login và register, trả `429` kèm `Retry-After` mà không khóa chéo luồng login |
| **Tổng** | **14 test classes** | **Đa tầng** | **123** | **123/123** | **0 failures, 0 errors, 0 skipped** |

> [!NOTE]
> Tệp [`Phase1ConcurrencyProbe.java`](../../src/test/java/org/example/Phase1ConcurrencyProbe.java) được giữ nguyên cấu trúc các assertion làm bằng chứng thực nghiệm cho lỗi đồng thời của Pha 1; tệp này không chạy trong `./mvnw test` mặc định do quy ước đặt tên `*Probe.java` của Surefire (chỉ xóa 1 dấu `}` thừa ở dòng 305 để khớp cú pháp biên dịch Java từ baseline).

---

## 3. Kiểm chứng chi tiết lớp đồng thời (`ConcurrencyCorrectnessTests` C01 đến C13)

Mười ba kịch bản trong [`ConcurrencyCorrectnessTests.java`](../../src/test/java/org/example/concurrency/ConcurrencyCorrectnessTests.java) dùng `CountDownLatch` đồng bộ xuất phát đồng thời trên MySQL 8.4 thật, đối chứng trực diện với 10 probe `C01` đến `C10` của Pha 1 và mở rộng thêm ca `C11` đến `C13`:

| Kịch bản | Thiết lập thực nghiệm Pha 2 | Pha 1 (`Phase1ConcurrencyProbe`) | Kết quả Pha 2 (`ConcurrencyCorrectnessTests`) | Bất biến được chứng minh |
| :--- | :--- | :--- | :--- | :--- |
| **C01** | 20 khách đặt đồng thời món `id=1` (`stock=10`, mỗi khách 1 suất) | Oversell & Lost Update (Part A) / Deadlock 1213 (Part B) | **Đúng 10 đơn `201`, 10 phản hồi `409 INSUFFICIENT_STOCK`, 0 lỗi `5xx`**. `stock_quantity = 0`, `version = initialVersion + 10`, tổng số lượng bán = `10` | `INV-01`, `INV-02` |
| **C02** | 10 luồng cùng gửi `POST /api/orders` trên cùng tài khoản (`userId=4`) | Deadlock `CannotAcquireLockException` | **Đúng 1 đơn `201`, 9 phản hồi `400 EMPTY_CART`, 0 lỗi `5xx`**. Tồn kho trừ 1 lần, giỏ hàng sạch | `INV-03`, `INV-07` |
| **C03** | 5 luồng cùng hủy đơn `PENDING` (`id=1001`) qua `DELETE /api/orders/1001` | 2 luồng cùng trả `200`, lost update hoàn kho | **Đúng 1 phản hồi `200`, 4 phản hồi `409 INVALID_ORDER_TRANSITION`, 0 lỗi `5xx`**. Hoàn kho đúng 1 lần (`+2` món 1, `+2` món 5) | `INV-04`, `INV-05` |
| **C04** | Part A: 5 lượt đua `Employee confirm` vs `Customer cancel`; Part B: Employee hủy `1002` (`CONFIRMED`) và đua hủy `1003` (`PROCESSING`) | Cả 2 cùng trả `200` với trạng thái mâu thuẫn | **Đúng 1 bên `200`, bên còn lại `409 INVALID_ORDER_TRANSITION`** (0 lần cả hai cùng thắng). Khi Employee hủy `1002`/`1003`, `confirmedBy` & `confirmedAt` được bảo toàn nguyên vẹn | `INV-05`, Audit Trail |
| **C05** | Test đủ `ETag` tươi ngay trên response `PUT` (chaining `PUT` nối tiếp không cần `GET`), `428` thiếu precondition cho cả metadata và tồn kho, `409` stale version, Two-Admin concurrent `PUT`, Admin mở form cũ vs checkout, `If-Match`, và 6 lượt đua song song Admin `PUT` vs Customer checkout | Admin ghi đè mù mất 5 suất đã checkout | `428 VERSION_PRECONDITION_REQUIRED`, `409 CONCURRENCY_CONFLICT` chặn mọi form/giao dịch cũ và cuộc đua 2 Admin; `PUT` tăng `version`/`ETag` tức thì; 6 lượt đua bảo toàn đúng công thức tồn kho và 0 lỗi `5xx` | `ADR-002` / `OD-02` |
| **C06** | 5 lượt chạy đồng thời `orderService.create(4L)` và `cartService.addToCart(4L, food 3, qty 2)` | Không kiểm soát thứ tự snapshot | Tổng số lượng món 3 trong đơn mới + giỏ hàng còn lại luôn bằng chính xác `2` (tuần tự hóa nhất quán qua Lock Anchor `users`) | `INV-06`, `INV-07` |
| **C07** | 5 vòng x 8 khách đặt đồng thời món `(1, 2)` và `(2, 1)` đảo ngược (`stock=5` mỗi món) | **5/5 lượt dính Deadlock 1213** | **5/5 vòng: đúng 5 đơn `201`, 3 phản hồi `409 INSUFFICIENT_STOCK`, 0 lỗi `5xx`**. Đồng thời xác minh `OrderDto.items` vẫn giữ thứ tự giỏ `[2, 1]` | `ADR-001` (`foodId ASC`) |
| **C08** | Giỏ gồm món 1 (đủ) và món 14 (`stock=1 < 2`, rồi `INACTIVE`) khi checkout | An toàn nhờ `@Transactional` | Rollback toàn bộ: ném `INSUFFICIENT_STOCK` / `FOOD_UNAVAILABLE`, giữ nguyên tồn kho món 1, không tạo đơn, giữ nguyên giỏ | Atomicity |
| **C09** | Gửi `POST /api/orders` thành công, sau đó gửi lại lần 2 (mô phỏng retry sau timeout) | `400 EMPTY_CART` | Lần 1 `201`, lần 2 `400 EMPTY_CART`, tổng đơn của user chỉ tăng `1` và kho trừ đúng `1` lần | `ADR-004` (`OD-06`) |
| **C10** | Part A: 10 luồng `addToCart(+1)` trên món đã có `qty=2`; Part B: 8 luồng `addToCart(+1)` đồng thời cho `userId=6` chưa có giỏ | Lost update (`1 -> 2` thay vì `6`); race `uq_carts_user` | Part A: **10/10 trả `200`, `finalQty = 12`**. Part B: **8/8 trả `200`, đúng `1` dòng `carts`, `finalQty = 8`** | `INV-06`, First-Cart Race |
| **C11** | Admin gọi `DELETE /api/foods/{id}` (ngừng bán `INACTIVE`) đồng thời với Customer checkout cùng món ăn nhiều vòng liên tiếp | Chưa có bài test cạnh tranh deactivate vs checkout dưới `REPEATABLE READ` | Customer chỉ nhận `201` (trước deactivate) hoặc `409 FOOD_UNAVAILABLE` (`findByIdForUpdate` chẩn đoán đúng trạng thái), 0 lỗi `500` và không báo nhầm `INSUFFICIENT_STOCK` | `OD-01`, `INV-08` |
| **C12** | Admin ngừng bán món (`DELETE`), ẩn danh/Customer/Employee truy vấn `GET /api/foods/{id}` và list/search, Admin đọc lại món `INACTIVE` với `ETag`, nhập kho và kích hoạt bán lại | Admin không đọc được món `INACTIVE` (`404`) và `DELETE` không trả `ETag` | `DELETE` trả `204` kèm `ETag`; public/Customer/Employee nhận `404`; `ADMIN` đọc `200` kèm `ETag`, bị `409` nếu gửi version cũ và mở bán lại thành công với `ETag` mới | `ISSUE A` (`ADR-002`) |
| **C13** | Hai Admin sửa metadata đồng thời, `PUT` metadata thiếu/sai version, `PUT` metadata đua với `PUT` tồn kho, và `DELETE` tuần tự/đồng thời với `PUT` | `PUT` metadata không có version ghi đè mất cập nhật mới hoặc phục sinh món đã `DELETE` | `PUT` metadata thiếu version trả `428`; stale version trả `409`; mọi cuộc đua 2 Admin và `DELETE` vs `PUT` chỉ có đúng 1 bên thắng, không phục sinh món đã `DELETE` | `ISSUE B` (`ADR-002`) |

---

## 4. Kiểm chứng migration, ràng buộc dữ liệu & truy vấn (`DatabaseMigrationAndQueryTests`)

Bảy bài kiểm thử trong [`DatabaseMigrationAndQueryTests.java`](../../src/test/java/org/example/DatabaseMigrationAndQueryTests.java) chạy trên các container MySQL 8.4 độc lập (`FRESH_MYSQL` và `PHASE1_MYSQL`):
1. **`freshDbRunsV1AndV2MigrationsAndEnforcesAllCheckConstraints`:** Xác nhận `flyway_schema_history` có `version 1` và `version 2` (`success=true`); 3 cột `version` kiểu `bigint NOT NULL DEFAULT 0`; 3 composite index mới và không có index dư cho `order_items`; đồng thời xác minh MySQL trả mã lỗi **`3819`** khi vi phạm từng ràng buộc trong 5 `CHECK` (`chk_foods_stock_quantity`, `chk_foods_price`, `chk_cart_items_quantity`, `chk_order_items_quantity`, `chk_order_items_unit_price`).
2. **`existingPhase1DbUpgradesViaFlywayBaselineAndPreservesSeedDataAndTotals`:** Khởi tạo DB bằng `db/schema.sql` + `db/seed.sql` (0 cột `version`), chạy Flyway với `Phase1BaselineValidator`, `baselineOnMigrate(true)` và `baselineVersion("1")`. Kết quả: `version 1 (BASELINE)` và `version 2 (SQL)` thành công; 100% số dòng ở 7 bảng (`8 users`, `6 categories`, `18 foods`, `5 carts`, `6 cart_items`, `8 orders`, `16 order_items`) và tổng tiền của cả 8 đơn seed (`1001`..`1008`) được bảo toàn nguyên vẹn.
3. **`orderListingUsesConstantQueryCountWithoutHhh000104AndPreservesTotalsAndOrder`:** Chèn thêm 30 đơn đa món, bật `hibernate.generate_statistics=true` và gắn `ListAppender` theo dõi log `org.hibernate`. Với các kích thước trang `1, 5, 20, 50` (cả `CUSTOMER` lẫn `EMPLOYEE`), số lượng prepared statements đều **$\le 3$**; trang vượt biên (`page=1000`) và bộ lọc rỗng đều **$\le 2$**; tổng tiền và thứ tự `createdAt DESC` khớp chính xác; **0 cảnh báo `HHH000104`**.
4. **`atomicRepositoryHelpersSyncOnlyTargetEntityInL1CacheAndRespectVersions`:** Chứng minh `PersistenceContextSync.refreshIfManaged` chỉ làm mới đúng `Food`/`Order` bị cập nhật nguyên tử, giữ nguyên các entity `User` và `Cart` trong L1 cache (`entityManager.contains(...) == true`), đồng thời kiểm tra `confirmOrderAtomic`, `advanceStatusAtomic`, `cancelOrderAtomic` từ chối sai version/trạng thái và bảo toàn `confirmedBy`/`confirmedAt`.
5. **`explainQueriesVerifyMysql84PlansForFoodsAndOrders`:** Chạy `ANALYZE TABLE` và xác minh kế hoạch `EXPLAIN` của MySQL 8.4 ghi nhận các chỉ mục `idx_foods_status_cat_id`, `idx_orders_user_status_created`, `idx_orders_status_type_created` và `uq_order_items_order_food`.
6. **`flywayBaselineGuardRejectsForeignIncompleteOrDirtySchemasWithoutPartialMutation`:** Kiểm chứng [`Phase1BaselineValidator`](../../src/main/java/org/example/platform/config/Phase1BaselineValidator.java) ném `FlywayException` từ chối an toàn (không tạo `flyway_schema_history`, không sửa schema) đối với cả 3 tình huống bất thường được kiểm thử: (a) DB chứa bảng ngoại lai (`unrelated_items`), (b) DB không đủ 7 bảng Pha 1 (`incomplete_schema_test` chỉ có bảng `users`), và (c) dữ liệu preflight vi phạm ràng buộc `CHECK` (`foods.stock_quantity = -3`); ngoài ra cơ chế từ chối DB đã có sẵn cột `version` cũng được cài đặt trong `Phase1BaselineValidator`.
7. **`u2ManualRollbackRestoresFkIndexPreservesDataAndAllowsCleanV2Remigration`:** Kiểm chứng trên DB cô lập `u2_rollback_test` (`V1 -> V2 -> seed.sql`): xác nhận InnoDB đã xóa `fk_orders_user` khi tạo `idx_orders_user_status_created`, thực thi trực tiếp Mục B trong [`U2__phase2_rollback_manual.sql`](migrations/U2__phase2_rollback_manual.sql) thành công không lỗi `1553`, xác nhận ràng buộc khóa ngoại `fk_orders_user` vẫn chặn `user_id` không hợp lệ (`1452`), bảo toàn 100% dữ liệu 7 bảng và tổng tiền 8 đơn, sau đó migrate lại `V2` sạch sẽ.

---

## 5. Kiểm thử end-to-end Docker Compose, reset harness, N+1 & B6 conservation

### 5.1. Kiểm thử API black-box (`scripts/test-endpoints.py`) & reset harness (`scripts/test_reset_database.py`)
- Trên stack Docker Compose cô lập (cổng `18081` / `13306`, MySQL 8.4 + `schema.sql` + `seed.sql` + Backend tự động chạy Flyway baseline `V1 -> V2` và `ddl-auto: validate`), kịch bản `scripts/test-endpoints.py` sau đợt sửa có mục tiêu đạt **211 passed, 0 failed**, `cleanupVerified=True`, `fatal=None`. Kết quả bao quát xác thực JWT, phân quyền 3 vai trò, quyền `ADMIN` đọc và mở bán lại món `INACTIVE` trong khi public và khách bị từ chối `404`, `ETag` trên cả `GET`/`POST`/`PUT`/`DELETE`, nối tiếp `If-Match`, `428 VERSION_PRECONDITION_REQUIRED` cho cả cập nhật có và không có `stockQuantity`, `409 CONCURRENCY_CONFLICT` khi sai version, checkout và hủy đơn hoàn tồn kho.
- Kiểm tra khởi động lại `docker compose restart backend` và bộ `scripts/test_reset_database.py` (**7/7 OK**) đã xác nhận trước đó trên mốc `155f971`.

### 5.2. Đo thực tế SQL N+1 trên `byteme-bench-mysql`
Thử nghiệm gọi `GET /api/orders?page=0&size=20` lặp 50 request warm (mỗi lần trả 5 đơn hàng):
- **Net `Com_select` / request:** **3.00** (đúng 3 truy vấn: `findPageIds`, `findAllWithItemsByIds`, `countMatching`).
- **Net `Questions` / request:** **8.00** (bao gồm 3 truy vấn dữ liệu và các câu lệnh giao thức/transaction/connection của HikariCP và MySQL), giảm 50% so với **16 Questions** đo được ở Pha 1.

### 5.3. Đợt chạy B6 Conservation Audit sau `reset-db.sql`
*(Lưu ý phân biệt: bảng tổng hợp `all_results.json` ghi nhận lượt B6 nằm trong chuỗi suite B0 đến B7 với 6,317 requests và 139 đơn `201 Created`; đợt chạy dưới đây là phiên B6 kiểm toán độc lập chạy ngay sau `reset-db.sql` và truy vấn trực tiếp MySQL trước khi B7 xóa lại dữ liệu.)*

Để kiểm chứng bất biến bảo toàn tồn kho trong điều kiện tải tranh chấp cao sau khi đưa DB về trạng thái chuẩn `reset-db.sql`, kịch bản `b6_checkout.js` được chạy với **20 VUs trong 40 giây**, phát sinh tổng cộng **6,325 HTTP requests** (`addToCart` + `POST /api/orders` trên 3 tài khoản khách và 5 món `14..18`):
- **Phản hồi `POST /api/orders`:**
  - **166** đơn thành công (`201 Created`, `checkout_success`)
  - **2,992** từ chối tranh chấp tồn kho (`409 Conflict`, `checkout_conflicts_409`)
  - **3** phản hồi giỏ rỗng (`400 Bad Request`, `EMPTY_CART`)
  - **0** lỗi `5xx` / Deadlock (`checks = 100%`)
- **Kiểm toán trực tiếp trên MySQL 8.4 sau khi kết thúc đợt chạy:**
  - `total_orders = 174` (chính xác bằng `8` đơn seed + `166` đơn `201 Created` mới)
  - `neg_stock_count = 0` (không có bản ghi nào âm tồn kho)
  - Bảo toàn tồn kho (`tồn cuối + tổng đã bán = tồn ban đầu`) khớp chính xác trên cả 5 món mục tiêu `14..18`:
    - Món `14`: `45 + 35 = 80`
    - Món `15`: `0 + 30 = 30`
    - Món `16`: `7 + 38 = 45`
    - Món `17`: `35 + 35 = 70`
    - Món `18`: `17 + 33 = 50`

### 5.4. Kiểm tra trên Kaggle CPU ngày 09/12/2026

[Manifest](../../kaggle/results/phase2-final-kaggle/kaggle_environment_manifest.json) ghi SHA-256 của hai JAR cùng các tệp đầu vào. [JSON tổng hợp](../../kaggle/results/phase2-final-kaggle/kaggle_benchmark_summary.json) ghi nhận Flyway Pha 2 thực hiện thành công V1 (`BASELINE`) và V2 (`SQL`).

| Phép kiểm tra | Pha 1 | Pha 2 |
|---|---:|---:|
| B4 · Request lỗi / tổng request | 1 / 28,933 | 0 / 11,366 |
| B5 · Kiểm tra phân trang đạt | 5/5 | 5/5 |
| B5 · SELECT / request | 7 | 3 |
| B6 · HTTP 201 / 409 / 400 / 5xx khi đặt đơn | 186 / 2,666 / 4 / 22 | 156 / 1,841 / 15 / 0 |
| B6 · Đơn trong DB kể cả 8 đơn mẫu | 194 | 164 |
| B6 · Tồn cuối + số suất đã bán so với tồn đầu | 286 / 275 | 275 / 275 |
| B6 · Số món có tồn âm | 0 | 0 |

B4 Pha 2 đạt 11,363/11,363 kiểm tra HTTP nhưng vượt ngưỡng P95 và P99. B5 đạt cả năm kiểm tra về tổng số đơn, trang không trùng, thứ tự, quyền sở hữu và chi tiết món.

B6 không đặt ngưỡng k6. Hai kiểm tra trên mỗi lần đặt đơn đều thất bại khi gặp 5xx, nên 22 phản hồi 5xx của Pha 1 tạo ra 44 lượt kiểm tra thất bại. Pha 2 đạt 4,024/4,024 lượt kiểm tra vì script chấp nhận 201, 400 và 409. Chỉ có HTTP status nên chưa thể quy từng phản hồi cho một lỗi nghiệp vụ hay lỗi DB cụ thể. Xem [đối soát từng món và log k6](../../kaggle/results/phase2-final-kaggle/README.md).
