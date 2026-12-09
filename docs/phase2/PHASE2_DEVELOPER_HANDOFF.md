# ByteMe Phase 2: Quick Developer Handoff Guide

> **Dành cho Kỹ sư Phát triển Phần mềm (Developer Quick-Start Handoff Guide)**
> **Dự án:** ByteMe: Restaurant Ordering System Backend
> **Nhánh Làm Việc:** `TungBeng` | **Baseline Commit SHA:** `510f6415b6af535ceec77213f0b0c7d5082123f7` (`p1-frozen-for-phase2`)
> **Tài liệu Đặc tả Chi tiết (Source of Truth):** [`docs/phase2/PHASE2_FINAL_REQUIREMENTS_AND_DESIGN_SPEC.md`](./PHASE2_FINAL_REQUIREMENTS_AND_DESIGN_SPEC.md)
> **Nhật ký Phản biện Kỹ thuật:** [`docs/phase2/PHASE2_SPEC_REVIEW_LOG.md`](./PHASE2_SPEC_REVIEW_LOG.md)
> **Trạng thái Tài liệu:** `READY_FOR_APPROVAL`. **Tuyệt đối KHÔNG viết mã nguồn trước khi được phê duyệt Cổng G0**.

---

## 1. NỀN TẢNG PHA 1 BẮT BUỘC BẢO VỆ (CURRENT BASELINE ASSETS)

Hệ thống Pha 1 đã hoàn thiện phần khung nghiệp vụ và đang vận hành ổn định:
- **Công nghệ nền tảng**: Java 21 LTS, Spring Boot 3.5.16, Spring MVC, Spring Data JPA / Hibernate 6.6, MySQL 8.4 LTS InnoDB.
- **Mô hình kiến trúc**: **Layered Monolith** thuần túy:
  $$\text{Client / k6} \longrightarrow \text{Security Filter} \longrightarrow \text{Controllers} \longrightarrow \text{Services (@Transactional)} \longrightarrow \text{Repositories} \longrightarrow \text{MySQL 8.4}$$
- **Bảo mật & Phân quyền**: Spring Security, JWT RS256 (khóa bất đối xứng RSA 2048-bit), BCrypt cost factor 10, phân quyền RBAC (`CUSTOMER`, `EMPLOYEE`, `ADMIN`), kiểm soát sở hữu tài nguyên (User Ownership).
- **18 REST API hoàn chỉnh**: Giữ nguyên 100% URL paths, HTTP methods, cấu trúc DTO records, và snapshot tiền tệ `BigDecimal`.
- **CSDL 7 bảng cốt lõi**: `users`, `categories`, `foods`, `carts`, `cart_items`, `orders`, `order_items`. Quan hệ có ràng buộc khóa ngoại (Foreign Key) và chỉ mục khóa chính/duy nhất.
- **Bảo toàn snapshot lịch sử**: Bảng `order_items` lưu trữ bất biến các trường snapshot `food_name`, `unit_price`, `quantity` tại thời điểm checkout; tổng tiền đơn được tính động từ items.
- **Kiểm thử cơ sở**: 90 bài test Surefire (Unit + WebMvc + Testcontainers MySQL) **đang PASS 100% (90/90 PASS)**.
- **Tài liệu hợp đồng**: Hợp đồng OpenAPI 3.0 tĩnh tại `src/main/resources/static/openapi.yaml`.

---

## 2. NHỮNG LỖI & ĐIỂM NGHẼN BẮT BUỘC PHẢI SỬA (KEY FINDINGS)

1. **Bán vượt tồn kho (Overselling & Lost Update - F-01)**: `FoodService.reserveStock` kiểm tra và trừ tồn kho bằng mã Java in-memory không có khóa bảo vệ $\to$ 2 luồng checkout cùng lúc gây bán âm kho hoặc sai lệch số dư tồn (Probe C01 Part A).
2. **Deadlock 1213 khi Checkout (F-02)**: Chèn `order_items` tự động tạo Foreign Key Shared Lock (S-Lock) trên bảng `foods`, sau đó câu lệnh trừ kho đòi Exclusive Lock (X-Lock) $\to$ Sinh chu trình Deadlock vòng tròn giữa 2 đơn hàng, trả về lỗi HTTP 500 unhandled (Probe C01 Part B, C07, Kịch bản tải B6).
3. **Mất cập nhật giỏ hàng (Lost Update - F-03)**: Thao tác thêm/sửa món trong giỏ hàng xử lý in-memory $\to$ Nhiều luồng cùng bấm tăng số lượng bị mất mát cập nhật (Probe C10: 5 lần tăng +1 chỉ thành 2).
4. **Tranh chấp hủy đơn & chuyển trạng thái (F-04)**: 2 luồng cùng hủy 1 đơn hàng đều thành công; Confirm và Cancel chạy song song sinh trạng thái bất nhất (Probe C03, C04).
5. **Admin PUT ghi đè mất tồn kho (F-05)**: Admin sửa thông tin món ăn bằng giá trị tồn kho tuyệt đối ghi đè làm mất số lượng khách vừa đặt mua thành công (Probe C05).
6. **Hai checkout cùng một giỏ hàng (F-06)**: Phát sinh deadlock chu trình và lỗi unhandled khi 2 luồng cùng checkout 1 giỏ (Probe C02).
7. **Thiếu xử lý lỗi xung đột 409 toàn diện (F-07)**: `GlobalErrors` chưa bắt `TransactionSystemException` bọc deadlock khi commit ngoài repository, làm trôi lỗi ra ngoài thành HTTP 500 INTERNAL_ERROR.
8. **Vấn nạn N+1 Query trên `GET /api/orders` (F-08)**: Duyệt lazy collection `order.getItems()` trong vòng lặp làm phát sinh 16 đến 22 câu lệnh SQL phụ cho mỗi request (Kịch bản tải B5: 712K queries trong 60s).
9. **Quét bảng khi tìm kiếm món ăn (F-09)**: Truy vấn `LIKE %keyword%` quét toàn bộ bảng `foods`, thiếu chỉ mục kết hợp với `category_id`.
10. **CSDL thiếu ràng buộc CHECK & Migration có phiên bản (F-10, F-11)**: Chưa có `CHECK (stock_quantity >= 0)` ở tầng CSDL và thiếu công cụ quản lý migration (Flyway).

---

## 3. KIẾN TRÚC MỤC TIÊU & GIAO THỨC ĐỒNG THỜI (TARGET ARCHITECTURE)

Xây dựng hệ thống theo mô hình **"Performance- and Concurrency-Improved Layered Monolith"** với các giao thức kỹ thuật chuẩn hóa:

### 3.1. Trừ kho nguyên tử & phối hợp Persistence Context (`OD-01`)
- Thực thi câu lệnh **Atomic Conditional SQL Update**:
  ```sql
  UPDATE foods
  SET stock_quantity = stock_quantity - :qty, version = version + 1, updated_at = :now
  WHERE id = :id AND stock_quantity >= :qty AND status = 'ACTIVE';
  ```
- **Phối hợp JPA Persistence Context**:
  * **CẢNH BÁO:** Không sử dụng `@Modifying(clearAutomatically = true)` một cách tùy tiện trong các giao dịch phức hợp, vì việc xóa 1st-level cache sẽ làm detached các thực thể đã tải trước đó (`User`, `Cart`, `Order`), tiềm ẩn nguy cơ mất dữ liệu dirty checking hoặc gây `LazyInitializationException`.
  * Khuyến nghị: Thực thi câu lệnh Atomic SQL trừ kho ở đầu quy trình checkout, sử dụng projection query để lấy metadata (giá, tên món) mà không nạp đối tượng `Food` đầy đủ vào EntityManager.
  * Mọi đường ghi cập nhật `foods` đều tăng `version = version + 1` (Checkout, Cancel refund, Admin PUT, Soft-delete) để kích hoạt `OptimisticLockingFailureException` khi có xung đột.

### 3.2. Tuần Tự Hóa Giỏ Hàng & Khóa Neo Người Dùng (`OD-03`)
- **Khóa Neo (Lock Anchor)**: Thực hiện khóa dòng đại diện người dùng trên bảng `users` (`SELECT id FROM users WHERE id = :userId FOR UPDATE`) cho **toàn bộ các đường ghi**:
  * `POST /api/cart/items` (thêm món / cộng dồn)
  * `PUT /api/cart/items/{id}` (đặt lại số lượng tuyệt đối)
  * `DELETE /api/cart/items/{id}` (xóa món)
  * `POST /api/orders` (checkout và xóa giỏ)
- **Giải quyết First-Cart Race**: Do `GET /api/cart` không tạo dòng mới trong `carts`, 2 request thêm món đầu tiên của user mới sẽ được tuần tự hóa an toàn qua dòng `users` tương ứng, loại bỏ hoàn toàn vi phạm khóa duy nhất `uq_carts_user`.
- **Thứ tự khóa toàn cục (Global Lock Hierarchy)**:
  $$\text{users (theo userId)} \longrightarrow \text{foods (sắp xếp strictly theo food\_id ASC)} \longrightarrow \text{orders / order\_items}$$
- **Kiểm soát Timeout & Deadlock (Bỏ mọi tuyên bố an toàn tuyệt đối)**:
  * Không tuyên bố "an toàn tuyệt đối" hay "loại bỏ 100% mọi deadlock".
  * Dưới tải dồn dập, các luồng xếp hàng chờ khóa user row có thể chạm ngưỡng `innodb_lock_wait_timeout` (khuyến nghị cấu hình 5 đến 10s cho web transaction).
  * Hệ thống bắt ngoại lệ timeout và deadlock, chuyển đổi thành HTTP 409 Conflict có kiểm soát.

### 3.3. State Machine Đơn Hàng & Hoàn Tồn Kho Đúng Một Lần (`OD-04`)
- **Ma trận chuyển trạng thái và phân quyền**:
  * **Customer**: Chỉ được phép hủy đơn hàng ở trạng thái `PENDING` (`DELETE /api/orders/{id}`).
  * **Employee**: Được phép hủy đơn hàng ở các trạng thái `PENDING`, `CONFIRMED`, `PROCESSING` (`PUT /api/orders/{id}/status`). Tuyệt đối không được hủy đơn `SHIPPING` hoặc `COMPLETED`.
- **Cơ chế Exactly-Once Stock Restoration**:
  * Chuyển trạng thái sang `CANCELLED` bằng câu lệnh Conditional Update tại CSDL:
    ```sql
    UPDATE orders
    SET status = 'CANCELLED', cancelled_at = :now, version = version + 1, updated_at = :now
    WHERE id = :orderId AND status IN (:allowedStatuses) AND version = :expectedVersion;
    ```
  * Chỉ khi `affectedRows == 1`, luồng chiến thắng mới được phép hoàn trả tồn kho từng món (theo thứ tự `food_id ASC`). Nếu `affectedRows == 0`, từ chối ngay với HTTP 409 `INVALID_ORDER_TRANSITION` và **không được hoàn kho**.
- **Tính toàn vẹn Audit & Rollback**:
  * Đơn hàng đã `CONFIRMED` bị hủy bởi Employee: giữ nguyên vẹn vết lịch sử `confirmed_by` và `confirmed_at`; ghi nhận thêm `cancelled_at`.
  * Mọi bước nằm trọn vẹn trong ranh giới `@Transactional`. Nếu hoàn kho gặp sự cố, toàn bộ giao dịch rollback về trạng thái ban đầu.

### 3.4. Quản Lý Migration Bằng Flyway Community Edition (`OD-05`)
- Cấu trúc thư mục: `src/main/resources/db/migration/`
  * `V1__init_baseline_schema.sql`: Snapshot nguyên vẹn cấu trúc bảng Pha 1 (`schema.sql`).
  * `V2__phase2_concurrency_and_constraints.sql`: Bổ sung 3 cột `version` (`foods`, `orders`, `cart_items`), 5 ràng buộc `CHECK`, 3 chỉ mục composite.
- **Chiến lược cho mọi môi trường**:
  * *CSDL đã có sẵn (Existing DB)*: Cấu hình `spring.flyway.baseline-on-migrate: true`, `baseline-version: 1`. Chạy preflight check xác nhận dữ liệu cũ không vi phạm CHECK constraint trước khi áp dụng V2.
  * *CSDL mới tạo & Testcontainers*: Chạy tuần tự V1 $\to$ V2 trên CSDL trắng.
  * *Tách rời Seed Data*: `seed.sql` được tách độc lập, chỉ nạp trong profile dev/test, không nằm trong Flyway migration script.
  * *Khôi phục lỗi DDL*: Do MySQL có implicit commit cho DDL, chuẩn bị sẵn script rollback thủ công `U2__phase2_rollback.sql` và bắt buộc chạy thử (dry-run) trên disposable container kèm bản backup `mysqldump`.

### 3.5. Triệt Tiêu N+1 Query Trên `GET /api/orders`
- **Mục tiêu cốt lõi**: Đảm bảo số lượng câu truy vấn SQL độc lập với kích thước trang $N$ (độ phức tạp $O(1)$ thay vì $O(N)$), đồng thời bảo toàn 100% phân trang, sắp xếp, quyền sở hữu dữ liệu và cấu trúc DTO.
- **Tiêu chí đo lường định lượng**: Số câu lệnh SQL phát sinh cho 1 request `GET /api/orders` (trang 20 đơn) **cố định ở mức $\le 3$ câu SQL** trên MySQL Hibernate log:
  1. Câu 1: Query đếm tổng số bản ghi phục vụ phân trang (`SELECT count(o.id) FROM orders o WHERE ...`).
  2. Câu 2: Query lấy danh sách ID đơn hàng trên trang kèm điều kiện sắp xếp (`SELECT o.id FROM orders o WHERE ... ORDER BY o.created_at DESC LIMIT 20 OFFSET 0`).
  3. Câu 3: Query nạp toàn bộ chi tiết items bằng mệnh đề batch IN (`SELECT oi FROM order_items oi WHERE oi.order_id IN (:pageOrderIds)`).

### 3.6. Chuẩn Hóa Phân Loại Lỗi Xung Đột Concurrency HTTP 409
- **Cơ chế bắt lỗi chính xác**: Không bắt mọi `TransactionSystemException` rồi chuyển bừa thành 409.
- Kỹ sư phải kiểm tra căn nguyên gốc rễ (Root Cause) bằng `NestedExceptionUtils.getMostSpecificCause(e)`:
  * Ánh xạ sang **HTTP 409 CONCURRENCY_CONFLICT** nếu nguyên nhân thuộc nhóm:
    - `OptimisticLockingFailureException` (xung đột version).
    - `CannotAcquireLockException` / `PessimisticLockingFailureException` (timeout hoặc deadlock trực tiếp từ repo).
    - `SQLException` với Vendor Error Code = **1213** (Deadlock) hoặc **1205** (Lock wait timeout) được bọc trong `TransactionSystemException` lúc commit.
  * Mọi nguyên nhân khác (vi phạm constraint nghiệp vụ, lỗi runtime, lỗi hạ tầng không xác định) **bắt buộc giữ nguyên HTTP 500 INTERNAL_ERROR** kèm log chi tiết stack trace để điều tra.

---

## 4. BẢNG TỔNG HỢP 6 QUYẾT ĐỊNH KỸ THUẬT MỞ (`OPEN_DECISION`)

> [!IMPORTANT]
> Toàn bộ các quyết định dưới đây đang ở trạng thái **`PROPOSED`** hoặc **`DEFERRED`**.
> **Chỉ có Chủ dự án / Tech Lead mới có thẩm quyền chuyển trạng thái sang `APPROVED`.**

| Mã OD | Tiêu Đề Quyết Định | Trạng Thái Đề Xuất | Giải Pháp Kỹ Thuật Đề Xuất | Cảnh Báo & Rủi Ro Kỹ Thuật |
| :---: | :--- | :---: | :--- | :--- |
| **`OD-01`** | Phối hợp Atomic Stock SQL, `@Version` & Persistence Context | **`PROPOSED`** | Atomic SQL update trực tiếp tại DB kết hợp tăng `version = version + 1`. Không lạm dụng `clearAutomatically=true` để tránh detached entity; thực thi trừ kho trước khi nạp entity hoặc dùng projection query. | Nếu dùng `clearAutomatically=true` sai vị trí, EntityManager sẽ detach các entity đã load (`User`, `Cart`), gây mất dirty flush hoặc `LazyInitializationException`. |
| **`OD-02`** | Version Precondition cho Admin PUT Stock (`PUT /api/foods/{id}`) | **`PROPOSED`** | Hỗ trợ trường `expectedVersion` trong body (hoặc header `If-Match`). Có 2 cấp độ: Full Protection (nếu gửi version $\to$ chặn 409 nếu stale) và Transitional Legacy (nếu không gửi version $\to$ ghi đè mù quáng kèm log cảnh báo `WARN [AUDIT_UNPROTECTED_ADMIN_WRITE]`). | Trường `expectedVersion` tùy chọn KHÔNG thể bảo vệ stale write đầy đủ đối với client cũ. Cần lộ trình deprecate sang bắt buộc ở pha sau. |
| **`OD-03`** | Lock Anchor trên `users` cho toàn bộ thao tác ghi giỏ & checkout | **`PROPOSED`** | Sử dụng dòng `users` (`userRepository.findByIdForUpdate(userId)`) làm điểm neo tuần tự hóa cho mọi thao tác ghi giỏ hàng và checkout. Giải quyết triệt để cuộc đua tạo giỏ đầu tiên (First-Cart Race). Thứ tự khóa: `users` $\to$ `foods (ASC)` $\to$ `orders`. | Loại bỏ tuyên bố "an toàn tuyệt đối". Các request dồn dập của cùng user có thể chạm `innodb_lock_wait_timeout` và phải được bắt chuyển đổi thành 409. |
| **`OD-04`** | State Machine chuyển trạng thái đơn hàng & hoàn kho một lần | **`PROPOSED`** | Phân quyền rõ ràng: Customer chỉ hủy `PENDING`; Employee hủy `PENDING`, `CONFIRMED`, `PROCESSING`. Chuyển trạng thái bằng Conditional Update tại DB; chỉ khi `affectedRows == 1` mới kích hoạt hoàn kho (theo thứ tự `food_id ASC`). Giữ nguyên `confirmed_by`/`confirmed_at` khi hủy đơn. | Nếu không kiểm tra `affectedRows`, nguy cơ hoàn kho 2 lần hoặc xung đột đồng thời giữa Customer và Employee. |
| **`OD-05`** | Quản lý Schema Migration có phiên bản qua Flyway | **`PROPOSED`** | Dùng Flyway Community Edition: `V1__init_baseline_schema.sql` (P1 snapshot), `V2__phase2_concurrency_and_constraints.sql` (P2 changes). Cấu hình `baseline-on-migrate: true`, `baseline-version: 1` cho CSDL cũ; chạy V1 $\to$ V2 cho DB mới/Testcontainers. Tách riêng `seed.sql`. | MySQL DDL có implicit commit; migration lỗi không tự rollback được, bắt buộc có script rollback thủ công `U2__*.sql` và dry-run. |
| **`OD-06`** | Hoãn lại Idempotency-Key & Giới hạn của retry bằng `EMPTY_CART` | **`DEFERRED`** | **HOÃN LẠI (DEFERRED sang các pha sau).** Minh bạch hóa giới hạn: HTTP 400 `EMPTY_CART` khi retry không phải là Idempotency hoàn chỉnh (không trả về `OrderDto`, không biết kết quả nếu không gọi `GET /api/orders`, và nếu bấm thêm món mới rồi retry sẽ tạo đơn trùng). | Giúp giữ phạm vi đồ án sinh viên tinh gọn, tập trung 100% vào các bài kiểm thử tranh chấp cốt lõi P0. |

---

## 5. THỨ TỰ CÔNG VIỆC TRIỂN KHAI (ROADMAP 16 TASKS)

Kỹ sư phát triển thực hiện tuần tự theo 16 nhiệm vụ trong Backlog:

```
[G0: Phê Duyệt Cổng G0 & Chốt OD-01..OD-06]
                    │
                    ▼
[IMP-00: Thiết Lập Quyết Định Mở & Tài Liệu Hóa ADRs]
                    │
                    ├─────────────────────────────► [IMP-02: Bộ Harness Concurrency Tests Mới]
                    │                                       │
                    ▼                                       ▼
[IMP-01: DDL Migration V2 (Version, CHECK, Index)] ──► [IMP-03: Trừ Kho Nguyên Tử Foods]
                    │                                       │
                    ├─────────────────────────────► [IMP-04: Tuần Tự Hóa Giỏ Hàng & Khóa Anchor]
                    │                                       │
                    │                                       ▼
                    ├─────────────────────────────► [IMP-05: State Machine & Hoàn Kho Đơn Hàng]
                    │                                       │
                    │                                       ▼
                    ├─────────────────────────────► [IMP-06: Hợp Đồng Admin Sửa Kho & Precondition]
                    │                                       │
                    │                                       ▼
                    ├─────────────────────────────► [IMP-07: Chuẩn Hóa Lỗi 409 Tại GlobalErrors]
                    │                                       │
                    │                                       ▼
                    ├─────────────────────────────► [IMP-08: Cập Nhật Hợp Đồng OpenAPI Spec]
                    │
                    ▼
[IMP-09: Triệt Tiêu N+1 Order List (<= 3 SQL)] ──► [IMP-10: Đánh Giá Composite Index Tìm Kiếm] ──► [IMP-11: Bảo Mật & Giám Sát]
                                                            │
                                                            ▼
                                             [IMP-12: Hồi Quy Toàn Bộ 90 Tests & Đóng Gói (G2)]
                                                            │
                                                            ▼
                                             [IMP-15: Benchmark Đối Chứng Trên Kaggle CPU (G3)]
```

*Ghi chú:* Hai nhiệm vụ tùy chọn `IMP-13` (Idempotency Key) và `IMP-14` (Runtime Pool Tuning) ở mức ưu tiên P2/Conditional, chỉ thực hiện khi có yêu cầu phê duyệt riêng.

### Bảng Chi Tiết Phân Công Backlog:

| Mã Task | Tên Nhiệm Vụ Kỹ Thuật | Ưu Tiên | Phụ Thuộc (Depends On) | Phạm Vi Tác Động (Files Affected) | Tiêu Chí Nghiệm Thu (Acceptance Criteria) |
| :---: | :--- | :---: | :---: | :--- | :--- |
| **`IMP-00`** | Chốt các quyết định mở & lập tài liệu ADR | P0 | Gate G0 | `docs/phase2/` | Toàn bộ OD-01..OD-06 được ký duyệt chính thức. |
| **`IMP-01`** | Thiết lập Flyway Migration V1 & V2 | P0 | `IMP-00` | `pom.xml`, `db/migration/`, `application.yml` | Flyway migrate mượt mà trên DB cũ lẫn mới; CHECK constraint hoạt động. |
| **`IMP-02`** | Xây dựng bộ harness Concurrency Tests mới | P0 | `IMP-00` | `src/test/.../concurrency/` | Harness đa luồng độc lập, assertions tích cực, không dùng probe cũ. |
| **`IMP-03`** | Trừ kho nguyên tử & sắp xếp `food_id ASC` | P0 | `IMP-01`, `02` | `FoodRepository.java`, `OrderService.java` | 100 luồng checkout tồn 10 $\to$ bán đúng 10, tồn không âm, không deadlock 1213. |
| **`IMP-04`** | Khóa neo User Row & tuần tự hóa giỏ hàng | P0 | `IMP-01`, `02` | `UserRepository.java`, `CartService.java` | 5 luồng cùng thêm +1 $\to$ kết quả bằng 6; race tạo giỏ đầu tiên không gây lỗi 500. |
| **`IMP-05`** | State Machine đơn hàng & hoàn kho đúng 1 lần | P0 | `IMP-01`, `02`, `03` | `OrderRepository.java`, `OrderService.java` | 2 luồng cùng hủy đơn $\to$ hoàn kho đúng 1 lần; Employee hủy được CONFIRMED. |
| **`IMP-06`** | Hợp đồng Admin PUT Stock & Version Precondition | P0 | `IMP-01`, `03` | `FoodController.java`, `FoodService.java` | Stale update bị chặn HTTP 409; legacy update ghi log audit cảnh báo. |
| **`IMP-07`** | Chuẩn hóa phân loại ngoại lệ đồng thời HTTP 409 | P0 | `IMP-03`, `04`, `05` | `GlobalErrors.java`, `ErrorCode.java` | Root cause deadlock/timeout/versioning chuyển thành 409; lỗi khác giữ 500. |
| **`IMP-08`** | Cập nhật tài liệu hợp đồng OpenAPI 3.0 | P0 | `IMP-06`, `07` | `resources/static/openapi.yaml` | Đồng bộ 100% mã lỗi 409 và trường `expectedVersion`. |
| **`IMP-09`** | Triệt tiêu N+1 Query trên `GET /api/orders` | P0 | `IMP-01` | `OrderRepository.java`, `OrderService.java` | 1 request lấy 20 đơn sinh $\le 3$ câu lệnh SQL ($O(1)$ thay vì $O(N)$). |
| **`IMP-10`** | Đánh giá chỉ mục Composite cho tìm kiếm món | P1 | `IMP-01` | `V2__...sql`, `FoodRepository.java` | Bảo toàn tìm kiếm tiếng Việt; tận dụng index khi kèm lọc danh mục. |
| **`IMP-11`** | Bảo vệ cấu hình BCrypt & chuẩn hóa Logging | P1 | `IMP-07` | `application.yml`, `SecurityConfig.java` | Giữ nguyên cost 10; bổ sung log có cấu trúc cho xung đột khóa. |
| **`IMP-12`** | Kiểm thử hồi quy toàn diện 90 Baseline Tests | P0 | Toàn bộ P0 | Toàn bộ `src/test/` | **Chính xác 90/90 baseline tests PASS 100%**; bộ Concurrency mới PASS 100%. |
| **`IMP-13`** | Cơ chế Idempotency-Key cho Checkout | P2 | `IMP-05` | *Hoãn lại sang pha sau* | Chỉ kích hoạt khi có yêu cầu phê duyệt riêng (`OD-06`). |
| **`IMP-14`** | Tinh chỉnh thông số HikariCP Runtime Pool | P2 | `IMP-03`, `07` | `application.yml` | Chỉ tinh chỉnh khi có dữ liệu profiling kết nối thực tế. |
| **`IMP-15`** | Thực thi Benchmark đối chứng Kaggle Cloud | P0 | `IMP-12` (Gate G3) | `tools/` | Chạy sau khi code/test hoàn tất 100%; lập báo cáo Ablation Study. |

---

## 6. CÁC QUY TẮC BẤT KHẢ XÂM PHẠM (STRICT GUARDRAILS)

1. **KHÔNG phá vỡ Hợp đồng API (API Contracts)**: Tuyệt đối không đổi URL, không đổi HTTP methods, không đổi tên trường trong Request/Response JSON của 18 API Pha 1.
2. **KHÔNG hạ thấp tiêu chuẩn kiểm thử**:
   - Không được sửa giảm số lượng assertion trong các bài kiểm thử gốc.
   - Không được xóa bỏ bất kỳ bài test nào trong số 90 baseline tests.
   - Giữ nguyên file probe cũ `Phase1ConcurrencyProbe.java` làm bằng chứng điều tra; tạo file mới cho bộ test hồi quy đồng thời của Pha 2.
3. **KHÔNG đổi BCrypt Cost Factor**: Giữ nguyên `cost = 10` trong `BCryptPasswordEncoder`. Tuyệt đối không giảm cost để làm đẹp chỉ số benchmark.
4. **KHÔNG dùng `JOIN FETCH` collection kèm pagination một cách ngây thơ**: Tránh cảnh báo `HHH000104` gây phân trang trong bộ nhớ JVM (Memory OOM).
5. **KHÔNG đưa công nghệ phân tán phức tạp vào**: Tuyệt đối không cài đặt Microservices, Kafka, RabbitMQ, Redis khi chưa có bằng chứng thực nghiệm bắt buộc.
6. **KỶ LUẬT GIT & BẢO MẬT**:
   - Không commit trực tiếp lên nhánh `master`.
   - Không thực hiện `git push` khi chưa có sự đồng ý của Hội đồng Kỹ thuật.
   - Giữ các tệp ghi chú và cấu hình cục bộ nằm ngoài git index thông qua `.git/info/exclude` hoặc `.gitignore`.
   - Tuyệt đối không commit private key RSA (`*.pem`) hay secret credentials.

---

## 7. ĐỊNH NGHĨA HOÀN THÀNH (DEFINITION OF DONE - DOD)

Một nhiệm vụ kỹ thuật chỉ được đánh dấu **DONE** khi thỏa mãn đồng thời toàn bộ các điều kiện sau:
- [ ] Code được tích hợp sạch sẽ, tuân thủ kiến trúc phân tầng Layered Monolith.
- [ ] Có Unit test hoặc Testcontainers Integration test chứng minh chức năng hoạt động đúng.
- [ ] Kiểm thử hồi quy 90 baseline tests đạt tỷ lệ vượt qua **100% (90/90 PASS)**.
- [ ] Bộ kiểm thử Concurrency mới đạt tỷ lệ vượt qua **100% PASS**, không có overselling, lost update hay deadlock 500.
- [ ] Số câu lệnh SQL phát sinh cho `GET /api/orders` cố định ở mức **$\le 3$ câu lệnh SQL/request** ($O(1)$).
- [ ] Toàn bộ tài liệu DDL migration (Flyway V1, V2) và hợp đồng OpenAPI 3.0 được cập nhật tương ứng.

---

## 8. CÁC LỆNH KIỂM THỬ BẮT BUỘC TRƯỚC KHI BÀN GIAO

Trước khi tạo Pull Request hoặc báo cáo nghiệm thu Cổng G2, kỹ sư phải chạy và đính kèm log đầu ra của 3 bộ kiểm thử bắt buộc:

1. **Bộ Kiểm thử Hồi quy Cơ sở (Baseline Regression Suite)**:
   ```powershell
   .\mvnw.cmd clean test
   ```
   *Yêu cầu*: **Chính xác 90/90 tests PASS**, không có bất kỳ Failure hay Error nào.

2. **Bộ Kiểm thử Tranh chấp Đồng thời Pha 2 (Concurrency Correctness Suite)**:
   ```powershell
   .\mvnw.cmd test -Dtest=ConcurrencyCorrectnessTests
   ```
   *Yêu cầu*: Toàn bộ các kịch bản kiểm thử đồng thời phải **PASS 100%**, xác nhận các bất biến tồn kho, trạng thái đơn và giỏ hàng được giữ vững.

3. **Kiểm tra Số lượng Truy vấn N+1 (N+1 Query Verification)**:
   ```powershell
   python scripts/measure_n_plus_one.py
   ```
   *Yêu cầu*: Số lượng câu truy vấn SQL phát sinh cho 1 request `GET /api/orders` (trang 20 đơn) **phải $\le 3$ câu lệnh SQL**.
