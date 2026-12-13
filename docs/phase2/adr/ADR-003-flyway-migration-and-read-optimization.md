# ADR-003: Chiến lược Flyway migration, ràng buộc dữ liệu và tối ưu hóa đường đọc (`IMP-09`, `IMP-10`)

## 1. Title & Metadata

| Thuộc tính | Giá trị |
| :--- | :--- |
| **Mã ADR** | `ADR-003` |
| **Tiêu đề** | Chuyển đổi sang Flyway Migration Có Phiên bản, Triệt tiêu N+1 Query (`GET /api/orders`) và Đánh giá Chỉ mục Thực chứng |
| **Tác giả / Vai trò** | Principal Software Architect & Independent Senior Reviewer |
| **Ngày tạo** | `2026-11-16` |
| **Trạng thái** | `ACCEPTED` (`OD-05`, `IMP-09`: `ACCEPTED`; `IMP-10`: `ACCEPTED WITH CONDITION`) |
| **Quyết định liên quan** | `OD-05`, `IMP-09`, `IMP-10` |
| **Nhiệm vụ Backlog** | `IMP-01`, `IMP-09`, `IMP-10` |
| **Thành phần chính** | `pom.xml`, `application.yml`, `src/main/resources/db/migration/`, `schema.sql`, `OrderRepository.java`, `OrderService.java`, `FoodRepository.java` |

---

## 2. Context (Ngữ cảnh & Vấn đề)

1. **Quản lý Schema Pha 1 (`OD-05`, `F-10`, `F-11`):**
   - Pha 1 dùng duy nhất tệp `src/main/resources/db/schema.sql` với `CREATE TABLE IF NOT EXISTS` và cấu hình `spring.jpa.hibernate.ddl-auto: none` (`src/main/resources/application.yml#L20-L21`). Trên file này có ghi rõ nhận xét: `-- Initializes missing tables; existing tables are not automatically upgraded.`
   - Trong `compose.yaml` (`#L13-L14`), container `mysql:8.4` mount `./src/main/resources/db/schema.sql` vào `/docker-entrypoint-initdb.d/01-schema.sql:ro`. Các test tích hợp hiện hữu (`DatabaseDesignTests.java`, `OrderIntegrationTest.java`, v.v.) khởi tạo container với `.withInitScript("db/schema.sql")` và nạp `db/seed.sql`.
   - Pha 2 cần bổ sung các cột `version` (trên `foods`, `orders`, `cart_items`), các ràng buộc `CHECK` bảo vệ bất biến số học (`stock_quantity >= 0`, `price > 0.00`, `quantity > 0`, `unit_price >= 0.00`) và các chỉ mục đã được chứng minh. `CREATE TABLE IF NOT EXISTS` không thể nâng cấp các bảng đang tồn tại trong volume dữ liệu cũ.

2. **N+1 Query trên `GET /api/orders` (`IMP-09`, `F-08`):**
   - `OrderService.list()` (`src/main/java/org/example/service/OrderService.java#L71-L87`) gọi `orders.findPage(ownerId, statuses, type, page, size)` rồi gọi `OrderDto::fromEntity` (`src/main/java/org/example/dto/OrderDto.java#L18-L27`), trong đó truy cập `order.getItems()`.
   - Quan hệ `@OneToMany(mappedBy = "order", cascade = CascadeType.ALL)` trong `Order.java` (`#L71-L74`) mặc định là `FetchType.LAZY`. `OrderRepository.search()` (`src/main/java/org/example/repository/OrderRepository.java#L23-L31`) chỉ select `Order` không fetch `items`.
   - Thử nghiệm `B5` (`docs/phase2/performance-baseline-report.md`) ghi nhận 1 request `GET /api/orders?page=0&size=20` trả 5 đơn hàng sinh ra **16 SQL statements** (và tổng cộng 712,352 câu SQL trong 60s), tăng tuyến tính $O(N)$ theo số đơn trên trang.

3. **Truy vấn Tìm kiếm & Chỉ mục (`IMP-10`, `F-09`):**
   - `FoodRepository.searchActive()` (`src/main/java/org/example/repository/FoodRepository.java#L16-L22`) thực hiện `WHERE f.status = 'ACTIVE' AND (:categoryId IS NULL OR f.categoryId = :categoryId) AND (LOWER(f.name) LIKE LOWER(CONCAT('%', :keyword, '%')) ESCAPE '!' OR LOWER(f.description) LIKE LOWER(CONCAT('%', :keyword, '%')) ESCAPE '!') ORDER BY f.id`.
   - `OrderRepository` lọc theo `user_id`, `status`, `order_type` và sắp xếp `created_at DESC, id DESC`.
   - Cần tránh giả định sai về chỉ mục B-tree và tránh tạo chỉ mục trùng lặp với các index mà InnoDB tự động sinh ra cho Foreign Key (`category_id` trên `foods`, `user_id` trên `orders`).

---

## 3. Options Considered (Các phương án xem xét)

### 3.1. Cho Schema Migration (`OD-05`)
- **Phương án M1: Tiếp tục sửa tay `schema.sql` + chạy script `ALTER` thủ công:**
  Không theo dõi được lịch sử phiên bản DB, dễ lệch schema giữa local, Docker volume cũ, CI/Testcontainers và Kaggle.
- **Phương án M2: Flyway (`flyway-core` + `flyway-mysql`) với `V1` baseline + `V2` Pha 2, giữ nguyên `schema.sql` cho legacy test (Được chọn):**
  Quản lý DDL có phiên bản qua `flyway_schema_history`, tự động hỗ trợ cả DB mới lẫn DB Pha 1 hiện hữu (`baseline-on-migrate: true`, `baseline-version: 1`).
- **Phương án M3: Hibernate `ddl-auto: update`:**
  Không an toàn cho production, không tạo được `CHECK` constraints tường minh hay kiểm soát thứ tự/rollback DDL trên MySQL.

### 3.2. Cho Triệt tiêu N+1 Query trên `OrderRepository.findPage` (`IMP-09`)
- **Phương án R1: `JOIN FETCH o.items` hoặc `@EntityGraph` trực tiếp trên query có `Pageable`:**
  Hibernate không thể áp dụng `LIMIT/OFFSET` ở mức SQL khi `JOIN FETCH` một collection `@OneToMany` vì số dòng kết quả bị nhân bội bởi các `order_items`. Hibernate sẽ phát cảnh báo **`HHH000104: firstResult/maxResults specified with collection fetch; applying in memory`** và kéo toàn bộ bảng `orders` về JVM để phân trang!
- **Phương án R2: Chỉ dùng `@BatchSize` trên `Order.items`:**
  Giảm được xuống $O(N/B)$ nhưng vẫn phát sinh thêm truy vấn tùy kích thước lô và không đạt trần cứng $O(1) \le 3$ queries trong mọi cấu hình.
- **Phương án R3: Two-Stage Fetching đóng gói ngay bên trong `OrderRepository.findPage` (Được chọn):**
  Giai đoạn 1 phân trang chỉ lấy danh sách `orderId` (`findPageIds` với `Pageable`); giai đoạn 2 dùng `JOIN FETCH o.items` **không có `Pageable`** theo `WHERE o.id IN :ids` rồi khôi phục đúng thứ tự trang.

### 3.3. Cho Chỉ mục & Tìm kiếm (`IMP-10`)
- **Phương án I1: Tạo ngay chỉ mục trên `foods(name)` hoặc thay query tìm kiếm bằng `FULLTEXT`:**
  B-tree trên `foods(name)` không giúp ích cho `LOWER(name) LIKE '%keyword%'`; `FULLTEXT` thay đổi ngữ nghĩa khớp chuỗi con tiếng Việt và escape `!`, `%`, `_` (`FoodServiceTest#searchEscapesLikeWildcardsAndRejectsBadKeywords`).
- **Phương án I2: Giữ nguyên ngữ nghĩa `searchActive`, đánh giá `EXPLAIN ANALYZE` trên MySQL 8.4 trước khi chốt Composite Indexes (Được chọn với điều kiện):**
  Đo `EXPLAIN ANALYZE` trên dữ liệu mô phỏng quy mô lớn (D1/D2/D3) cho các chỉ mục lọc trước (`(status, category_id, id)` trên `foods`, `(user_id, status, created_at, id)` trên `orders`) trước khi đưa vào migration chính thức.

---

## 4. Trade-off Analysis (Phân tích đánh đổi)

| Hạng mục | Phương án được chọn | Lý do đánh đổi và lựa chọn |
| :--- | :--- | :--- |
| **Flyway (`OD-05`)** | `M2` (Flyway `V1` + `V2`, tách `seed.sql`, giữ `schema.sql`) | Đảm bảo DB mới chạy `V1 -> V2`, DB Pha 1 cũ baseline ở `1` rồi nâng cấp `V2`, còn `DatabaseDesignTests` dùng `db/schema.sql` vẫn PASS nguyên vẹn. Đánh đổi là phải kiểm soát rủi ro MySQL DDL Implicit Commit bằng script `U2` thủ công và preflight check. |
| **Read Path (`IMP-09`)** | `R3` (Two-Stage Fetching trong `OrderRepository.findPage`) | Tránh cảnh báo `HHH000104` (phân trang trên RAM của `R1`), giữ nguyên hợp đồng `OrderService.list()` và `OrderPage(content, page, size, totalElements)`, đạt **$\le 3$ SQL queries** (2 queries khi trang rỗng) độc lập với `page size`. Đánh đổi là thêm 1 bước sắp xếp lại `List<Order>` trong Java theo thứ tự `ids` từ Giai đoạn 1 (tối đa 100 phần tử vì `size <= 100`). |
| **Indexes (`IMP-10`)** | `I2` (`EXPLAIN ANALYZE` trước khi tạo index) | Không mất công bảo trì index vô ích cho `%keyword%` (vốn B-tree không tăng tốc được), chỉ thêm index nếu giảm rõ rệt số dòng quét ở `findActive`, lọc category, và `OrderRepository` listing mà không gây chậm đáng kể các lệnh ghi checkout/update. |

---

## 5. Decision (Quyết định được chọn)

### 5.1. `OD-05`: Triển khai Flyway Versioned Migration (`IMP-01`)
1. **Dependencies (`pom.xml`):**
   Thêm `org.flywaydb:flyway-core` và `org.flywaydb:flyway-mysql` (theo BOM Spring Boot 3.5.16).
2. **Cấu trúc tệp Migration (`src/main/resources/db/migration/`):**
   - `V1__init_baseline_schema.sql`: Chứa nguyên văn DDL baseline Pha 1 từ `src/main/resources/db/schema.sql` (7 bảng: `users`, `categories`, `foods`, `carts`, `cart_items`, `orders`, `order_items`).
   - `V2__phase2_concurrency_and_constraints.sql`:
     - Bổ sung 3 cột phiên bản:
       - `foods.version` (`BIGINT NOT NULL DEFAULT 0`, khớp `@Version Long` ở `ADR-002`)
       - `orders.version` (`BIGINT NOT NULL DEFAULT 0`, khớp `ADR-001`)
       - `cart_items.version` (`BIGINT NOT NULL DEFAULT 0`)
     - Bổ sung 5 ràng buộc `CHECK`:
       - `chk_foods_stock_quantity`: `CHECK (stock_quantity >= 0)`
       - `chk_foods_price`: `CHECK (price > 0.00)`
       - `chk_cart_items_quantity`: `CHECK (quantity > 0)`
       - `chk_order_items_quantity`: `CHECK (quantity > 0)`
       - `chk_order_items_unit_price`: `CHECK (unit_price >= 0.00)`
     - Các chỉ mục được xác minh bằng chứng từ `IMP-10` (Mục 5.3).
   - **Tài liệu khôi phục thủ công `U2__phase2_rollback_manual.sql`** (lưu tại [`docs/phase2/migrations/U2__phase2_rollback_manual.sql`](../migrations/U2__phase2_rollback_manual.sql), không đặt vào đường dẫn quét tự động của Flyway Community):
     - **Lưu ý quan trọng về MySQL DDL Implicit Commit:** Khác với PostgreSQL, MySQL 8.4 tự động implicit commit sau từng câu lệnh `ALTER TABLE` / `CREATE INDEX`. Nếu `V2` thất bại giữa chừng (ví dụ vi phạm `CHECK` do dữ liệu bẩn cũ), các `ALTER` trước đó đã được lưu vĩnh viễn và `flyway_schema_history` ghi trạng thái `success = 0`.
     - Quy trình bắt buộc: (1) Chạy SQL preflight check xác nhận không có dòng vi phạm 5 `CHECK` trên DB hiện hữu; (2) Sao lưu `mysqldump` trước khi migrate; (3) Nếu lỗi, chạy `U2__phase2_rollback_manual.sql` để gỡ phần DDL đã áp dụng rồi chạy `flyway repair` (hoặc restore dump).
3. **Vận hành trên 4 ngữ cảnh môi trường:**
   - **Fresh DB (trống):** Flyway thực thi tuần tự `V1` $\to$ `V2`.
   - **Existing Phase 1 DB:** Cấu hình trong `application.yml`:
     ```yaml
     spring:
       flyway:
         enabled: true
         baseline-on-migrate: true
         baseline-version: 1
     ```
     Flyway nhận diện bảng đã tồn tại, ghi nhận baseline ở `1`, rồi chỉ thực thi `V2`.
   - **Docker Compose (`compose.yaml`):** Nếu volume `mysql_data` mới tạo và `01-schema.sql` chạy trước, khi container `backend` khởi động, Flyway tự baseline `V1` và áp dụng `V2`; nếu volume đã có dữ liệu Pha 1 từ trước, Flyway cũng tự baseline `V1` và nâng cấp lên `V2`.
   - **Testcontainers & Tách biệt `seed.sql`:**
     - **Giữ nguyên `src/main/resources/db/schema.sql`** không chỉnh sửa để `DatabaseDesignTests` (`.withInitScript("db/schema.sql")`) và các test Pha 1 tương thích 100%.
     - **Tách riêng `seed.sql` khỏi Flyway migrations** vì `seed.sql` là dữ liệu mẫu không idempotent dành cho dev/test, được nạp riêng sau khi schema/migration sẵn sàng. Các test Spring Boot dùng `.withInitScript("db/schema.sql")` kết hợp `baseline-on-migrate: true` được `Phase1BaselineValidator` (`BEFORE_BASELINE` callback) xác minh đủ 7 bảng Pha 1, các cột bắt buộc, chưa có cột `version` và không vi phạm dữ liệu preflight trước khi baseline `V1` và nâng cấp `V2` (từ chối nâng cấp nếu là DB lạ hoặc schema lệch chuẩn); cấu hình Hibernate đặt `ddl-auto: validate`. Đồng thời bổ sung test kiểm chứng cho Fresh DB (`V1 -> V2`), Upgrade DB (`schema.sql -> V2`) và nhánh từ chối schema không hợp lệ.

### 5.2. `IMP-09`: Two-Stage Fetching trong `OrderRepository.findPage`
1. **Giữ nguyên API & Service Contract:**
   Không đổi chữ ký `OrderService.list(userId, role, status, type, page, size)` hay `OrderRepository.findPage(userId, statuses, type, page, size)`. Toàn bộ logic hai giai đoạn nằm trong `OrderRepository`.
2. **Chi tiết 2 giai đoạn:**
   - **Giai đoạn 1 (`findPageIds`):**
     ```java
     @Query("select o.id " + FILTER + " order by o.createdAt desc, o.id desc")
     List<Long> findPageIds(Long userId, Collection<OrderStatus> statuses, OrderType type, Pageable pageable);
     ```
     Thực thi `LIMIT/OFFSET` chuẩn ở mức MySQL chỉ trên cột khóa chính `id`. Nếu `ids.isEmpty()`, trả ngay `List.of()` (không chạy Giai đoạn 2).
   - **Giai đoạn 2 (`findAllWithItemsByIds`):**
     ```java
     @Query("select distinct o from Order o left join fetch o.items where o.id in :ids")
     List<Order> findAllWithItemsByIds(Collection<Long> ids);
     ```
     Không truyền `Pageable` vào câu lệnh `JOIN FETCH` nên **không bao giờ kích hoạt `HHH000104`**.
   - **Khôi phục thứ tự trang:**
     Trong `default List<Order> findPage(...)` của `OrderRepository`, ánh xạ kết quả Giai đoạn 2 vào `Map<Long, Order>` (theo `Order::getId`) và duyệt lại theo đúng danh sách `ids` của Giai đoạn 1. Thứ tự `Order.items` tiếp tục được bảo toàn bởi `@OrderBy("id")` trên `Order.items`.
3. **Độ phức tạp truy vấn:**
   - Trang có dữ liệu: **đúng 3 câu SQL** (`findPageIds` + `findAllWithItemsByIds` + `countMatching`), độ phức tạp $O(1)$ bất kể `size = 1`, `20`, hay `100`.
   - Trang rỗng: **đúng 2 câu SQL** (`findPageIds` + `countMatching`).

### 5.3. `IMP-10`: Điều kiện Đánh giá Chỉ mục bằng `EXPLAIN ANALYZE`
1. **Bác bỏ ngộ nhận về Substring `LIKE '%keyword%'`:**
   Chính thức ghi nhận trong kiến trúc rằng chỉ mục B-tree thông thường **không thể** đẩy tốc độ đối chiếu chuỗi con có wildcard đứng đầu (`LOWER(f.name) LIKE '%keyword%'`) hay biểu thức hàm `LOWER(...)` trên `name`/`description`. Không được đưa nhận định sai lệch này vào tài liệu hay báo cáo Pha 2.
2. **Phạm vi đánh giá thực nghiệm trước khi chốt Index trong `V2`:**
   Chạy `EXPLAIN ANALYZE` trên MySQL 8.4 với tập dữ liệu mở rộng (D1: 100 foods / 1k orders; D2: 1k foods / 10k orders; D3: 10k foods / 100k orders) để kiểm chứng hai nhóm chỉ mục ứng viên:
   - `foods`: `(status, category_id, id)`: đánh giá mức giảm rows scanned cho `findActive` (lọc category) và khoanh vùng tập ứng viên trước khi đánh giá `LIKE` trong `searchActive`.
   - `orders`: `(user_id, status, created_at, id)`: đánh giá hiệu quả tránh `Using filesort` / giảm rows examined cho `findPageIds` và `countMatching` của Customer (và kiểm tra thêm đường lọc Queue của Employee theo `status, created_at, id` / `status, order_type, created_at, id`, tránh tạo thừa index trùng tiền tố với `fk_orders_user`).
3. **Điều kiện chấp nhận (`ACCEPTED WITH CONDITION`):**
   Chỉ giữ lại trong `V2` những chỉ mục mà `EXPLAIN ANALYZE` chứng minh cải thiện rõ rệt kế hoạch truy vấn trên D1 đến D3 và không gây suy giảm chi phí ghi đáng kể trên luồng checkout.

---

## 6. Consequences (Hệ quả)

- **Tích cực:** Quản trị schema chặt chẽ giữa mọi môi trường; triệt tiêu N+1 trên `GET /api/orders` ($O(1) \le 3$ SQL queries); loại bỏ nguy cơ `HHH000104` phân trang trên RAM; tránh thêm index mù quán dựa trên phỏng đoán.
- **Chi phí / Lưu ý:**
  - Tăng nhẹ dung lượng lưu trữ của `foods`, `orders`, `cart_items` do thêm cột `version` (8 bytes/dòng) và chi phí duy trì index được chọn khi `INSERT`/`UPDATE`.
  - Các kịch bản test tích hợp hiện hữu (`OrderIntegrationTest`, `AuthIntegrationTest`, v.v.) cần được kiểm tra chạy với Flyway bật khi khởi động Spring Boot context (nhờ `baseline-on-migrate: true`).
  - Cần giữ `schema.sql` và `V1__init_baseline_schema.sql` khớp nhau để `DatabaseDesignTests` không bị lệch chuẩn Pha 1.

---

## 7. Rollback Plan (Kế hoạch hoàn tác)

1. **Hoàn tác `IMP-09` (Two-Stage Fetch):** Khôi phục `OrderRepository.findPage` gọi trực tiếp `search(...)` như Pha 1; không ảnh hưởng schema hay chữ ký `OrderService`.
2. **Hoàn tác `IMP-10` (Indexes):** Gỡ `CREATE INDEX` khỏi `V2` (hoặc `DROP INDEX ... ON ...` trong migration tiếp theo / `U2`).
3. **Hoàn tác `OD-05` / `V2` Migration:**
   - Do MySQL tự động commit DDL ngầm định, **bắt buộc sao lưu (`mysqldump`) trước khi chạy `V2` trên dữ liệu thật**.
   - Nếu `V2` lỗi hoặc phải hạ cấp, chạy `docs/phase2/migrations/U2__phase2_rollback_manual.sql` hoặc restore từ bản sao lưu `mysqldump`, sau đó xử lý bảng `flyway_schema_history`.
   - **Phát hiện và hiệu chỉnh `ERROR 1553` trên MySQL 8.4:** Trong `V1`, khóa ngoại `fk_orders_user` trên `orders(user_id)` dùng chỉ mục ẩn cùng tên. Khi `V2` tạo `idx_orders_user_status_created (user_id, status, created_at DESC, id DESC)`, MySQL 8.4 InnoDB tự động xóa chỉ mục `fk_orders_user` và gắn khóa ngoại `fk_orders_user` vào chỉ mục kết hợp mới. Do đó, script `U2` phải tạo lại `CREATE INDEX fk_orders_user ON orders (user_id);` **trước** khi thực hiện `DROP INDEX idx_orders_user_status_created ON orders;`, nếu không MySQL 8.4 sẽ từ chối bằng `ERROR 1553 (HY000)` trong khi lệnh `DROP INDEX` trước đó đã tự động commit. Quy trình này đã được kiểm chứng trên MySQL 8.4 cô lập trong `DatabaseMigrationAndQueryTests#u2ManualRollbackRestoresFkIndexPreservesDataAndAllowsCleanV2Remigration`, bảo toàn nguyên vẹn ràng buộc khóa ngoại `fk_orders_user` và cho phép migrate lại `V2` sạch sẽ.
   - **Lưu ý trung thực về `EXPLAIN`:** Chỉ mục B-tree hỗ trợ điều kiện tiền tố bình đẳng hoặc sắp xếp trên `orders` và `foods(status, category_id, id)`; với tìm kiếm `LOWER(f.name) LIKE '%keyword%'`, chỉ mục chỉ thu hẹp tập ứng viên khi lọc kèm `status` và `category_id` chứ không đánh chỉ mục trực tiếp được chuỗi con có wildcard đứng đầu.

---

## 8. Related Requirements (Yêu cầu & Bất biến liên quan)

- **Yêu cầu Pha 2:** `REQ-P0-06` (Database Integrity Migration), `REQ-P0-07` (Order Listing N+1 Optimization), `REQ-P1-01` (Catalog Search & Composite Index).
- **Bất biến nghiệp vụ:** `INV-01` (`CHECK stock_quantity >= 0` gia cố lớp DB), `INV-08` (Customer vẫn chỉ thấy đơn của mình khi tối ưu `findPage`), `INV-09` (Snapshot `OrderItem` đầy đủ trong `OrderDto`).
- **Benchmark:** `B4`/`B5` (Order List), `B1`/`B2` (Catalog/Search trên D1 đến D3).

---

## 9. Verification Strategy (Chiến lược kiểm chứng)

1. **Migration Tests (`TC-21`, `TC-22`):**
   - **Fresh Install (`TC-22`):** Khởi tạo MySQL 8.4 trống, chạy Flyway `V1 -> V2`, xác nhận đủ 7 bảng, 3 cột `version`, 5 `CHECK` constraints (thử `INSERT/UPDATE` `stock_quantity = -1`, `quantity = 0`, `price = 0` phải bị MySQL từ chối).
   - **Upgrade from Phase 1 (`TC-21`):** Khởi tạo DB bằng `db/schema.sql` + `db/seed.sql`, chạy Flyway với `baseline-on-migrate: true`, xác nhận toàn bộ dữ liệu seed bảo toàn nguyên vẹn và schema nâng cấp đầy đủ sang `V2`.
   - **Legacy Tests:** Chạy `DatabaseDesignTests` giữ nguyên 100% PASS.
2. **Two-Stage Fetch Tests (`TC-19`):**
   - Kiểm tra Hibernate Statistics / SQL count khi gọi `GET /api/orders?page=0&size=1`, `size=20`, `size=50` và trang rỗng (`page=1000`): xác nhận **$\le 3$ SQL queries** (2 khi rỗng), **không xuất hiện log `HHH000104`**, đúng `totalElements`, đúng thứ tự `createdAt DESC, id DESC`, đúng quyền sở hữu `CUSTOMER` vs `EMPLOYEE_QUEUE`.
3. **Index & Search Verification (`TC-20`):**
   - Lưu lại đầu ra `EXPLAIN ANALYZE` trên MySQL 8.4 trước và sau index trên dữ liệu D1/D2/D3.
   - Xác minh tìm kiếm tiếng Việt có dấu và ký tự đặc biệt `%`, `_`, `!` giữ nguyên kết quả chính xác như Pha 1.

---

## 10. Ghi chú đối chiếu mã nguồn `HEAD`

- `OrderRepository.findAllWithItemsByIds` giữ nguyên `order by o.createdAt desc, o.id desc` và `findPage` sắp xếp lại thực thể theo thứ tự `ids` từ Giai đoạn 1.
- Đánh giá quy mô lớn `IMP-10` / `TC-20` (`EXPLAIN ANALYZE` trên tập dữ liệu `D1`, `D2`, `D3`) **chưa được thực hiện** trong repo hiện tại.
- Trên tập dữ liệu nhỏ `seed.sql` (18 món ăn, 38 đơn hàng), `DatabaseMigrationAndQueryTests` xác nhận MySQL 8.4 thực tế chọn `key = fk_foods_category` cho truy vấn `foods` (chỉ mục `idx_foods_status_cat_id` nằm ở `possible_keys`) và chọn `idx_orders_user_status_created` / `idx_orders_status_type_created` kèm `Using filesort` cho truy vấn `orders`.
- Rollback `U2` đã được bổ sung bước `CREATE INDEX fk_orders_user ON orders (user_id);` để tránh `ERROR 1553` trên MySQL 8.4 và được kiểm chứng Mục B qua JDBC trên `u2_rollback_test`.
