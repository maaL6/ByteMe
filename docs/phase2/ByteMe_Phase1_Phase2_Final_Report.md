# Báo cáo tổng hợp đồ án: Hệ thống đặt đồ ăn ByteMe (Pha 1 & Pha 2)

- **Tên đề tài:** Thiết kế, Xây dựng và Tối ưu hóa Độ tin cậy Đồng thời cho Backend Hệ thống Đặt đồ ăn Một Nhà hàng (`ByteMe`)
- **Nền tảng công nghệ:** Java 21 LTS, Spring Boot 3.5.16, MySQL 8.4 (InnoDB), Spring Data JPA / Hibernate 6, Flyway, Spring Security (JWT RS256)
- **Nhánh phát triển:** `TungBeng` (dựa trên baseline Pha 1 commit `510f6415b6af535ceec77213f0b0c7d5082123f7`, tag `p1-frozen-for-phase2`)
Báo cáo kiểm thử ghi nhận 123/123 Maven tests, 211/211 kiểm tra API trên Docker Compose và 7/7 kiểm tra `test_reset_database.py`. Mục 7.2 giữ số liệu cục bộ ở mốc `155f971`. Mục 7.3 dùng [đối chứng Kaggle ngày 09/12/2026](../../kaggle/results/phase2-final-kaggle/README.md).

---

## Mục lục
- [Chương 1 (Mục A): Tổng quan bài toán, phạm vi Pha 1 & kiến trúc nền tảng](#chương-1-mục-a-tổng-quan-bài-toán-phạm-vi-pha-1--kiến-trúc-nền-tảng)
- [Chương 2 (Mục B): Kiểm toán thực chứng Pha 1 (Concurrency Forensics & Performance Baseline)](#chương-2-mục-b-kiểm-toán-thực-chứng-pha-1-concurrency-forensics--performance-baseline)
- [Chương 3 (Mục C): Yêu cầu Pha 2 & các quyết định kiến trúc (ADR-001 đến ADR-004)](#chương-3-mục-c-yêu-cầu-pha-2--các-quyết-định-kiến-trúc-adr-001-đến-adr-004)
- [Chương 4 (Mục D): Kiến trúc hệ thống cải tiến & luồng xử lý giao dịch](#chương-4-mục-d-kiến-trúc-hệ-thống-cải-tiến--luồng-xử-lý-giao-dịch)
- [Chương 5 (Mục E): Thiết kế cơ sở dữ liệu, Flyway migration & đồ thị khóa (Lock-Order DAG)](#chương-5-mục-e-thiết-kế-cơ-sở-dữ-liệu-flyway-migration--đồ-thị-khóa-lock-order-dag)
- [Chương 6 (Mục F): Tổng kết triển khai mã nguồn Pha 2](#chương-6-mục-f-tổng-kết-triển-khai-mã-nguồn-pha-2)
- [Chương 7 (Mục G): Kiểm chứng chất lượng và đối chiếu hiệu năng Pha 1 và Pha 2](#chương-7-mục-g-kiểm-chứng-chất-lượng-và-đối-chiếu-hiệu-năng-pha-1-và-pha-2)
- [Chương 8 (Mục H và I): Kết luận, giới hạn còn lại & lộ trình phát triển](#chương-8-mục-h-và-i-kết-luận-giới-hạn-còn-lại--lộ-trình-phát-triển)

---

## Chương 1 (Mục A): Tổng quan bài toán, phạm vi Pha 1 & kiến trúc nền tảng

### 1.1. Bài toán & Phạm vi nghiệp vụ
**ByteMe** là backend REST/JSON phục vụ đặt món cho **một nhà hàng duy nhất**, hỗ trợ đồng thời hai hình thức phục vụ là ăn tại chỗ (`DINE_IN`) và giao hàng tận nơi (`DELIVERY`). Hệ thống bao gồm **18 Use Cases (`UC01` đến `UC18`)** phân tách chặt chẽ theo 3 vai trò độc lập (không kế thừa quyền):
- **`CUSTOMER`:** Đăng ký (`UC01`), đăng nhập (`UC02`), xem và tìm kiếm thực đơn (`UC03` đến `UC05`), quản lý giỏ hàng cá nhân (`UC09` đến `UC12`), đặt đơn (`UC13`), xem chi tiết/danh sách đơn của mình (`UC14`, `UC18`) và hủy đơn khi còn ở `PENDING` (`UC15`).
- **`EMPLOYEE`:** Tiếp nhận và xác nhận đơn (`UC16`), cập nhật tiến độ xử lý (`UC17`: `PROCESSING`, `SHIPPING`, `COMPLETED`, `CANCELLED` ở các trạng thái hợp lệ) và tra cứu hàng đợi đơn hàng (`UC18`, `UC14`).
- **`ADMIN`:** Thêm mới (`UC06`), cập nhật (`UC07`) và ngừng kinh doanh món ăn theo cơ chế xóa mềm `INACTIVE` (`UC08`).

Quy tắc nghiệp vụ cốt lõi từ Pha 1:
- **Tính giá phía server & Snapshot:** Client không gửi danh sách món hay đơn giá khi checkout (`POST /api/orders`); hệ thống đọc từ giỏ hàng, tính tổng tiền từ giá hiện hành và lưu bất biến `food_name`, `unit_price` trong `order_items`.
- **Vòng đời đơn hàng & Hoàn kho:** Đơn `DINE_IN` đi qua `PENDING -> CONFIRMED -> PROCESSING -> COMPLETED`; đơn `DELIVERY` đi qua `PENDING -> CONFIRMED -> PROCESSING -> SHIPPING -> COMPLETED`. Khách hàng chỉ hủy ở `PENDING`; nhân viên được hủy ở `PENDING`, `CONFIRMED`, `PROCESSING` (giữ nguyên `confirmed_by`/`confirmed_at` nếu đã xác nhận).

### 1.2. Kiến trúc `Package-by-Layer` & Ranh giới Phụ thuộc
Mã nguồn tuân thủ kiến trúc phân tầng kỹ thuật với 5 lớp chính (`controller`, `service`, `repository`, `entity`/`dto`, `config`/`platform`/`common`), được kiểm chứng tự động bởi `ArchitectureTest` (ArchUnit 1.4.1):
- `controller` chỉ gọi `service`, không phụ thuộc `repository`.
- `service` chứa toàn bộ quy tắc nghiệp vụ và ranh giới `@Transactional`, không được import Spring Web, Servlet, JDBC, Spring Data, JPA/Hibernate hoặc gọi trực tiếp phương thức `JpaRepository` (`flush`, `saveAndFlush`).
- `repository` và `entity` đóng gói mọi truy cập dữ liệu và thao tác `EntityManager`.

### 1.3. Hạn chế cố hữu của Pha 1
Như đã ghi nhận trong [`docs/architecture-single-restaurant.md`](../architecture-single-restaurant.md) và [`docs/database-design.md`](../database-design.md), Pha 1 triển khai đúng khi thực thi tuần tự nhưng chưa có cơ chế khóa hàng, khóa lạc quan `@Version`, ràng buộc `CHECK` trong DDL, versioned migration hay tối ưu truy vấn N+1.

---

## Chương 2 (Mục B): Kiểm toán thực chứng Pha 1 (Concurrency Forensics & Performance Baseline)

Trước khi thiết kế Pha 2, mã nguồn Pha 1 được đóng băng tại tag `p1-frozen-for-phase2` (`510f6415...`) để tiến hành kiểm toán thực nghiệm trên MySQL 8.4 thật ([`concurrency-baseline-report.md`](concurrency-baseline-report.md) và [`performance-baseline-report.md`](performance-baseline-report.md)).

### 2.1. Kết quả kiểm toán đồng thời (`Phase1ConcurrencyProbe.java`: `C01` đến `C10`)
10 kịch bản kiểm thử tranh chấp dùng `CountDownLatch` đã tái hiện ổn định **6 nhóm vi phạm nghiêm trọng** trên Pha 1:

| Probe | Tên kịch bản | Phát hiện thực nghiệm trên Pha 1 (`MySQL 8.4`) | Nguyên nhân gốc rễ (RCA) |
| :---: | :--- | :--- | :--- |
| **C01** | Concurrent Checkout, Same Food | Part A: 2 luồng cùng đặt 6 suất trên tồn 10 $\to$ cả 2 thành công (bán 12/10, tồn còn 4). Part B: Deadlock 1213 | Kiểm tra `stockQuantity < quantity` trong JVM memory; chèn `order_items` lấy FK S-Lock trên `foods` trước khi flush `UPDATE foods` (xin X-Lock) |
| **C02** | Double Checkout, Same Cart | 1 đơn thành công, 1 luồng văng `CannotAcquireLockException` (Deadlock 1213) | Không khóa tuần tự giỏ hàng khi checkout |
| **C03** | Concurrent Order Cancellation | 2 luồng cùng hủy đơn `PENDING` đều trả HTTP `200`, lost update khi hoàn kho | Kiểm tra `status != PENDING` trong bộ nhớ, thiếu conditional update |
| **C04** | Confirm vs Cancel Race | `confirm()` và `cancel()` chạy đua đều trả `200`, DB lưu `CANCELLED` trong khi nhân viên nhận `CONFIRMED` | Thiếu khóa/phiên bản khi chuyển trạng thái |
| **C05** | Admin Stock Overwrite | Khách mua 5 suất (20 $\to$ 15), Admin PUT đặt tồn 25 $\to$ tồn cuối = 25, mất 5 suất vừa bán | `Food` không có `@Version` và API không kiểm tra precondition |
| **C07** | Reverse Multi-Food Deadlock | 2 giỏ `(1, 2)` và `(2, 1)` chạy đồng thời: **5/5 lượt dính Deadlock 1213** | Vòng lặp trừ kho không sắp xếp `foodId ASC` |
| **C10** | Cart Lost Update | 5 luồng `addToCart(+1)` từ `1`: tất cả commit thành công, kết quả cuối = `2` (mất 4 cập nhật) | Read-modify-write trên JVM không khóa hàng; thêm mới giỏ lần đầu dễ đụng `uq_carts_user` |

### 2.2. Kết quả đo hiệu năng cơ sở (`B0` đến `B7` Local & Kaggle Legacy)
1. **Xác thực ở Pha 1.** B3 trên máy local đạt 63.50 RPS (P50 62.28 ms) với BCrypt cost 10. B0 lịch sử trên Kaggle đạt 99.48 RPS, P95 8.55 giây với 25% request đăng nhập và tối đa 500 VU. B0 trên máy local có P95 642.55 ms, vượt ngưỡng 500 ms.
2. **N+1 Query trên `GET /api/orders` (`B5`):** Mỗi request lấy 5 đơn hàng sinh ra **16 `Questions`** trên MySQL do `Order.items` mặc định `FetchType.LAZY`, khuếch đại thành 712,352 câu truy vấn trong 60 giây.
3. **Deadlock & Tranh chấp Checkout (`B6`):** Trong 6,677 requests của `B6` Pha 1, phát sinh **1 InnoDB Deadlock (HTTP 500)** và **3,174 lỗi `400 EMPTY_CART`** do tranh chấp giỏ không đồng bộ.

---

## Chương 3 (Mục C): Yêu cầu Pha 2 & các quyết định kiến trúc (ADR-001 đến ADR-004)

Dựa trên bằng chứng Chương 2, dự án chốt 4 tài liệu Quyết định Kiến trúc (ADR) tại Cổng G0:

| Mã ADR | Quyết định (`OD`) & Nhiệm vụ | Tóm tắt giải pháp được chọn |
| :--- | :--- | :--- |
| **[`ADR-001`](adr/ADR-001-concurrency-and-transaction-protocol.md)** | `OD-01`, `OD-03`, `OD-04` (`IMP-03`..`05`, `07`) | **Atomic Conditional SQL** cho tồn kho `foods` (`stock_quantity >= :qty AND status = 'ACTIVE'`, `version = version + 1`); chẩn đoán thất bại bằng `findByIdForUpdate`; **User Row Lock Anchor** (`SELECT ... FOR UPDATE` trên `users` làm SQL đầu tiên); sắp xếp khóa **`foodId ASC`** (giữ thứ tự `OrderDto.items`); **Conditional Order State Transition** (`OrderDto.withTransition`, gắn quyền hoàn kho với `affectedRows == 1`); đồng bộ L1 cache đơn thực thể qua `PersistenceContextSync`; chuẩn hóa `GlobalErrors`. |
| **[`ADR-002`](adr/ADR-002-admin-food-inventory-contract.md)** | `OD-02` (`IMP-06`, `IMP-08`) | Bổ sung `@Version` trên `Food`; trả `version` và header `ETag` trên `GET /api/foods/{id}`, `POST /api/foods`, `PUT /api/foods/{id}` và `DELETE /api/foods/{id}`; cho phép `ADMIN` đọc cả món `INACTIVE` trên `GET /api/foods/{id}`. Mọi yêu cầu `PUT /api/foods/{id}` (kể cả khi chỉ sửa metadata và để trống `stockQuantity`) đều bắt buộc gửi `If-Match` hoặc `expectedVersion` (thiếu trả `428 VERSION_PRECONDITION_REQUIRED`, lệch trả `409 CONCURRENCY_CONFLICT`), đồng thời giữ nguyên tồn kho hiện tại nếu `stockQuantity == null`. |
| **[`ADR-003`](adr/ADR-003-flyway-migration-and-read-optimization.md)** | `OD-05` (`IMP-01`, `09`, `10`) | Tích hợp **Flyway** (`Phase1BaselineValidator` `BEFORE_BASELINE` guard + `ddl-auto: validate` + `V1` baseline + `V2` cột `version`, 5 `CHECK`, 3 composite index đã kiểm chứng `EXPLAIN`; giữ `schema.sql` tương thích legacy tests; kèm `U2` rollback thủ công khôi phục `fk_orders_user` trước khi xóa `idx_orders_user_status_created`). Tối ưu `GET /api/orders` bằng **Two-Stage Fetching** ($O(1) \le 3$ SQL, tránh `HHH000104`). |
| **[`ADR-004`](adr/ADR-004-deferred-scope-and-runtime-policy.md)** | `OD-06` (`IMP-13`, `IMP-14`) | Trì hoãn (`DEFERRED`) `Idempotency-Key` (`IMP-13`) và ghi minh bạch giới hạn `EMPTY_CART` trong `openapi.yaml`. Giữ cấu hình mặc định của Spring Boot trong `application.yml` (HikariCP `maximum-pool-size = 10`, Tomcat Max `200`, BCrypt cost `10`), chỉ truyền biến môi trường `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=50` trong các phiên chạy benchmark đối chứng. Bổ sung `CorrelationIdFilter`. |

---

## Chương 4 (Mục D): Kiến trúc hệ thống cải tiến & luồng xử lý giao dịch

### 4.1. Sơ đồ kiến trúc tổng thể Pha 2 (Package-by-Layer + Hardening)

```mermaid
flowchart TB
    Client["Client / Swagger UI / k6 / Test Harness"]
    Client -->|"HTTP / JSON + If-Match / X-Correlation-Id"| CorrFilter

    CorrFilter["CorrelationIdFilter (MDC correlationId + X-Correlation-Id)"]
    CorrFilter --> Security["Spring Security Filter Chain (JWT RS256 + RBAC + LoginIpFilter)"]

    subgraph App["Spring Boot 3.5.16 — Package-by-Layer Architecture"]
        direction TB
        subgraph Web["Tầng API / Web: controller & dto"]
            Controllers["AuthController | FoodController (ETag/If-Match) | CartController | OrderController"]
        end

        subgraph Biz["Tầng Nghiệp vụ: service (Độc lập Web & JPA/Hibernate)"]
            Services["RegisterService | LoginService | FoodService | CartService | OrderService"]
        end

        subgraph Data["Tầng Truy cập Dữ liệu: repository & entity"]
            Repos["UserRepository (lockIdForUpdate) | FoodRepositoryImpl (Atomic SQL)\nOrderRepository (Two-Stage Fetch) & OrderRepositoryImpl (Atomic State)\nCartRepository | PersistenceContextSync (L1 Single-Entity Refresh)"]
        end

        Common["common: GlobalErrors (409/428/500 + CorrelationId) | BusinessException"]
        Controllers --> Services
        Services --> Repos
        Controllers -.-> Common
    end

    Security --> Controllers
    Flyway["Flyway Migration (V1 Baseline -> V2 Constraints & Indexes)"] --> DB
    Repos --> DB[("MySQL 8.4 InnoDB (REPEATABLE READ)\n7 Bảng + version + 5 CHECK + 3 Composite Index")]
```

### 4.2. Sequence Diagram UC13: Tạo đơn hàng (checkout an toàn đồng thời)

```mermaid
sequenceDiagram
    autonumber
    actor Customer as Khách hàng
    participant Filter as CorrelationId + Security
    participant API as OrderController
    participant Order as OrderService
    participant Cart as CartService
    participant UserRepo as UserRepository
    participant Food as FoodService / FoodRepoImpl
    participant OrderRepo as OrderRepository
    participant DB as MySQL 8.4 (InnoDB)

    Customer->>Filter: POST /api/orders + Bearer JWT
    Filter->>API: AuthenticatedUser(customerId, CUSTOMER)
    API->>Order: create(customerId, request) [@Transactional]
    Order->>Order: applyOrderTypeRules(request)
    Order->>Cart: getItemsForCheckout(customerId)
    Cart->>UserRepo: lockIdForUpdate(customerId) [SQL ĐẦU TIÊN]
    UserRepo->>DB: SELECT id FROM users WHERE id = ? FOR UPDATE (X-Lock Anchor)
    Cart->>DB: SELECT carts & cart_items (sau khi giữ X-Lock)
    alt Giỏ hàng rỗng
        Order-->>Customer: 400 EMPTY_CART (Rollback)
    else Có món trong giỏ
        loop Duyệt món theo thứ tự foodId ASC
            Order->>Food: reserveStock(foodId, quantity)
            Food->>DB: UPDATE foods SET stock = stock - qty, version = version + 1 WHERE id = ? AND status = 'ACTIVE' AND stock >= qty
            alt affectedRows == 0
                Food-->>Customer: 404 FOOD_NOT_FOUND / 409 FOOD_UNAVAILABLE / 409 INSUFFICIENT_STOCK (Rollback toàn bộ)
            end
        end
        Order->>OrderRepo: save(Order PENDING + OrderItem theo thứ tự giỏ)
        OrderRepo->>DB: INSERT orders, order_items
        Order->>Cart: clearCart(customerId)
        Cart->>DB: DELETE cart_items
        Order->>DB: COMMIT
        Order-->>Customer: 201 Created + OrderDto + X-Correlation-Id
    end
```

### 4.3. Sequence Diagram UC15 / UC17: Hủy đơn hàng & hoàn kho đúng một lần

```mermaid
sequenceDiagram
    autonumber
    actor Actor as Customer / Employee
    participant Order as OrderService
    participant OrderRepo as OrderRepositoryImpl
    participant Food as FoodService / FoodRepoImpl
    participant DB as MySQL 8.4 (InnoDB)

    Actor->>Order: DELETE /api/orders/{id} hoặc PUT /status CANCELLED
    Order->>DB: SELECT orders + order_items WHERE id = ? (lấy status, expectedVersion)
    Order->>Order: Kiểm tra tồn tại (404), quyền (403), hợp lệ state machine (409)
    Order->>OrderRepo: cancelOrderAtomic(orderId, allowedStatuses, expectedVersion, now)
    OrderRepo->>DB: UPDATE orders SET status='CANCELLED', cancelled_at=:now, version=version+1 WHERE id=:id AND status IN (:allowed) AND version=:ver
    alt updated != 1 (giao dịch khác đã đổi trạng thái/version)
        Order-->>Actor: 409 INVALID_ORDER_TRANSITION (KHÔNG hoàn kho)
    else updated == 1
        OrderRepo->>OrderRepo: PersistenceContextSync.refreshIfManaged(Order)
        loop Duyệt OrderItem theo foodId ASC
            Order->>Food: releaseStock(foodId, quantity)
            Food->>DB: UPDATE foods SET stock = stock + qty, version = version + 1 WHERE id = ?
        end
        Order->>DB: COMMIT
        Order-->>Actor: 200 OK (giữ nguyên confirmedBy/confirmedAt nếu có)
    end
```

---

## Chương 5 (Mục E): Thiết kế cơ sở dữ liệu, Flyway migration & đồ thị khóa (Lock-Order DAG)

### 5.1. Lược đồ quan hệ (ERD) cập nhật Pha 2

```mermaid
erDiagram
    users ||--o| carts : "owns (Lock Anchor)"
    users ||--o{ orders : "places"
    users o|--o{ orders : "confirms (audit)"
    categories ||--o{ foods : "classifies"
    carts ||--o{ cart_items : "contains"
    foods ||--o{ cart_items : "references"
    orders ||--o{ order_items : "contains"
    foods ||--o{ order_items : "references"

    users {
        bigint id PK
        varchar email UK
        varchar phone UK
        varchar role
        varchar status
    }
    foods {
        bigint id PK
        bigint category_id FK
        varchar name UK
        decimal price "CHECK > 0"
        int stock_quantity "CHECK >= 0"
        varchar status
        bigint version "V2 @Version"
    }
    cart_items {
        bigint id PK
        bigint cart_id FK
        bigint food_id FK
        int quantity "CHECK > 0"
        bigint version "V2 @Version"
    }
    orders {
        bigint id PK
        bigint user_id FK
        varchar status
        bigint version "V2 @Version"
        varchar order_type
        bigint confirmed_by FK
    }
    order_items {
        bigint id PK
        bigint order_id FK
        bigint food_id FK
        varchar food_name "Snapshot"
        decimal unit_price "CHECK >= 0"
        int quantity "CHECK > 0"
    }
```

### 5.2. Flyway Migration (`V1`, `V2`), Guard nâng cấp (`Phase1BaselineValidator`) & Rollback thủ công (`U2`)
- **`V1__init_baseline_schema.sql`:** Khớp cấu trúc 7 bảng trong `schema.sql` gốc.
- **`Phase1BaselineValidator` & `ddl-auto: validate`:** Guard tại sự kiện `BEFORE_BASELINE` xác nhận sự tồn tại của 7 bảng, các cột bắt buộc, chưa có cột `version` và 0 vi phạm dữ liệu preflight trước khi cho phép `baseline-on-migrate: true` nâng cấp lên `V2`, ngăn baseline nhầm CSDL lạ hoặc thiếu bảng; Hibernate `ddl-auto: validate` xác minh entity khớp schema thực tế khi khởi động.
- **`V2__phase2_concurrency_and_constraints.sql`:**
  - Thêm 3 cột `version BIGINT NOT NULL DEFAULT 0` trên `foods`, `orders`, `cart_items`.
  - Thêm 5 ràng buộc `CHECK`: `chk_foods_stock_quantity` (`stock_quantity >= 0`), `chk_foods_price` (`price > 0.00`), `chk_cart_items_quantity` (`quantity > 0`), `chk_order_items_quantity` (`quantity > 0`), `chk_order_items_unit_price` (`unit_price >= 0.00`).
  - Thêm 3 chỉ mục: `idx_foods_status_cat_id (status, category_id, id)`, `idx_orders_user_status_created (user_id, status, created_at DESC, id DESC)`, `idx_orders_status_type_created (status, order_type, created_at DESC, id DESC)`.
- **`U2__phase2_rollback_manual.sql`:** Do MySQL thực hiện implicit commit cho từng lệnh DDL và InnoDB tự động xóa chỉ mục ẩn `fk_orders_user` khi tạo `idx_orders_user_status_created`, `U2` tách phần kiểm tra tiền điều kiện (`SECTION A`) và các lệnh tạo lại `fk_orders_user` trước khi xóa chỉ mục tổ hợp, gỡ `CHECK` và xóa cột `version` (`SECTION B`) để vận hành thủ công không vướng lỗi `ERROR 1553` sau khi sao lưu `mysqldump`.

### 5.3. Đồ thị khóa toàn cục (Global Lock-Order DAG)

```mermaid
flowchart LR
    U["users (by userId)\nLock Anchor FOR UPDATE"] --> C["carts / cart_items"]
    U --> F["foods (by foodId ASC)\nAtomic UPDATE X-Lock"]
    O["orders (existing orderId)\nConditional Atomic UPDATE"] --> F
    F --> OI["orders / order_items (new INSERT)\nFK S-Lock trên users đã được U bao hàm"]
```

Nhờ mọi đường dẫn giao dịch đều đi xuôi chiều trên đồ thị không chu trình này (không bao giờ giữ khóa `foods` hoặc `orders` rồi mới quay lại xin khóa `users`, và luôn truy cập nhiều `foods` theo `foodId ASC`), hệ thống ngăn chặn các chu trình deadlock ứng dụng như `C01`, `C02`, `C07`.

---

## Chương 6 (Mục F): Tổng kết triển khai mã nguồn Pha 2

| Nhóm thành phần | Tệp mã nguồn / Cấu hình | Vai trò cụ thể trong Pha 2 |
| :--- | :--- | :--- |
| **Entities & DTOs** | `Food.java`, `Order.java`, `CartItem.java`, `FoodDto.java`, `FoodRequest.java`, `OrderDto.java` | Bổ sung `@Version Long version`; mở rộng `FoodDto` (`version`) và `FoodRequest` (`expectedVersion`) kèm constructor tương thích ngược; thêm `OrderDto.withTransition(...)` tái sử dụng `fromEntity` |
| **Repositories** | `UserRepository.java`, `FoodRepository.java`, `FoodRepositoryCustom.java`, `FoodRepositoryImpl.java`, `OrderRepository.java`, `OrderRepositoryCustom.java`, `OrderRepositoryImpl.java`, `PersistenceContextSync.java` | `lockIdForUpdate`, `findByIdForUpdate`/`saveChanges` (`FoodRepository`), `decrementStockAtomic`, `incrementStockAtomic`, `findPageIds` + `findAllWithItemsByIds` (Two-Stage Fetch), `cancelOrderAtomic`, `confirmOrderAtomic`, `advanceStatusAtomic`, làm mới L1 cache chọn lọc |
| **Services** | `CartService.java`, `OrderService.java`, `FoodService.java` | Gọi `lockUser` đầu transaction, trừ/hoàn kho theo `foodId ASC`, chẩn đoán `updated == 0` bằng `findByIdForUpdate`, cổng `updated == 1` khi chuyển trạng thái, kiểm tra `If-Match`/`expectedVersion` & `428`/`409`, khóa dòng + xả `saveChanges` khi sửa/xóa món |
| **Controllers & Errors** | `FoodController.java`, `AuthJsonAdvice.java`, `BusinessException.java`, `GlobalErrors.java`, `MySqlAccountRepository.java` | Xuất header `ETag` (kể cả trên `DELETE`), cho phép `ADMIN` đọc món `INACTIVE`, giới hạn luồng đọc JSON xác thực ở 16 KB (`413`), phân loại mã lỗi SQL `22xxx` (`400`), `23xxx`/`3819` (`409 CONFLICT`), khóa lạc quan (`409 CONCURRENCY_CONFLICT`), `1213`/`1205` (`409 CONCURRENT_UPDATE`) và lỗi hệ thống (`500`) không lộ SQL thô hay PII |
| **Platform, Migration & Spec** | `Phase1BaselineValidator.java`, `CorrelationIdFilter.java`, `LoginIpFilter.java`, `LoginRateLimiter.java`, `openapi.yaml`, `application.yml`, `pom.xml`, `scripts/prepare-kaggle-dataset.py` | Guard Flyway `BEFORE_BASELINE`, `ddl-auto: validate`, giới hạn tốc độ đăng ký theo IP (`30/900s`), gắn `X-Correlation-Id` + MDC, cập nhật `openapi.yaml`, đóng gói bộ Kaggle dataset độc lập (`SHA256SUMS.txt`) |
| **Runtime & Deferred Policy** | `ADR-004` (`IMP-13`, `IMP-14`) | `IMP-13` (`Idempotency-Key`) giữ trạng thái `DEFERRED`. `IMP-14` giữ mặc định Spring Boot trong `application.yml` (HikariCP `10`, Tomcat `200`) và dùng biến môi trường HikariCP `50` cho các đợt chạy benchmark đối chứng. |

---

## Chương 7 (Mục G): Kiểm chứng chất lượng và đối chiếu hiệu năng Pha 1 và Pha 2

### 7.1. Kết quả kiểm thử tự động (sau toàn bộ chỉnh sửa Pha 2)
1. **Maven Test Suite (`.\mvnw.cmd -B test`):** **123 tests run, 0 failures, 0 errors, 0 skipped** trên 14 lớp test:
   - `ArchitectureTest`: **5/5** (ranh giới phân tầng ArchUnit)
   - `DatabaseDesignTests`: **10/10** | `DatabaseMigrationAndQueryTests`: **7/7** (bao gồm `Phase1BaselineValidator` từ chối DB lạ/bẩn và kiểm chứng rollback `U2` rồi migrate lại `V2`)
   - `ConcurrencyCorrectnessTests`: **13/13** (`C01` đến `C13` xác minh tích cực trên MySQL 8.4, bao gồm `C05` fresh `ETag` chaining + Two-Admin race, `C11` Admin deactivate vs checkout, `C12` Admin đọc và mở bán lại món `INACTIVE`, `C13` chặn ghi đè metadata cũ và đua `DELETE` với `PUT`)
   - `FoodServiceTest`: **13/13** | `OrderServiceTest`: **11/11** | `OrderWebTest`: **11/11** | `FoodCartSecurityTest`: **11/11**
   - `OrderIntegrationTest`: **14/14** | `AuthIntegrationTest`: **10/10** | `AuthWebAndServiceTest`: **10/10**
   - `AdaptersTest`: **2/2** | `RateLimiterTest`: **4/4** | `LoginIpFilterTest`: **2/2**
   *(Tệp `Phase1ConcurrencyProbe.java` giữ nguyên các assertion làm bằng chứng thực nghiệm Pha 1; chỉ bỏ dấu `}` dư ở dòng 305 để biên dịch sạch).*
2. **Docker Compose Black-box API (`scripts/test-endpoints.py`):** **211 passed, 0 failed**, `cleanupVerified=True`, `fatal=None` (bao gồm kiểm chứng live Flyway `V1 -> V2` + `ddl-auto: validate` trên MySQL 8.4 + `schema.sql` + `seed.sql`, `ADMIN` đọc và mở bán lại món `INACTIVE`, `DELETE` trả `ETag`, `PUT` metadata bắt buộc precondition `428`, `409`, bảo toàn kho khi checkout/cancel).
3. **Database Reset Harness (`scripts/test_reset_database.py`):** **7/7 OK**.
4. **Đo N+1 SQL thực tế (`byteme-bench-mysql`, `GET /api/orders?page=0&size=20` x 50 warm requests, mốc `155f971`):** **Net `Com_select`/req = 3.00** ($O(1)$), **Net `Questions`/req = 8.00** (giảm từ 16 `Questions` ở Pha 1).
5. **B6 Conservation Run riêng sau `reset-db.sql` (20 VUs / 40s / 6,325 HTTP requests, mốc `155f971`):** **166 `201 Created`**, **2,992 `409`**, **3 `400 EMPTY_CART`**, **0 `5xx` Errors** (`checks = 100%`). Kiểm toán MySQL: `total_orders = 174` (`8 seed + 166 mới`), `neg_stock_count = 0`, bảo toàn 100% trên cả 5 món `14..18` (`14: 45+35=80`, `15: 0+30=30`, `16: 7+38=45`, `17: 35+35=70`, `18: 17+33=50`).

### 7.2. Đối chiếu benchmark cục bộ (`B0` đến `B7`: Pha 1 và Pha 2, thuộc artifact `155f971`)

| Kịch bản | Pha 1 RPS | Pha 2 RPS | Pha 1 P95 (ms) | Pha 2 P95 (ms) | Pha 1 Fail % | Pha 2 Fail % | Đánh giá |
| :---: | :---: | :---: | :---: | :---: | :---: | :---: | :--- |
| **B0** Historical Loop | 689.81 | 665.98 | 642.55 | 710.93 | 0.00% | 0.00% | Giới hạn bởi 25% BCrypt ở 500 VUs |
| **B1** Menu Read | 2,168.96 | 1,984.77 | 32.99 | 52.71 | 0.00% | 0.00% | Đạt mọi ngưỡng |
| **B2** Search Read | 1,629.59 | 1,607.73 | 14.76 | 17.10 | 0.00% | 0.00% | Đạt mọi ngưỡng |
| **B3** Auth Token | 63.50 | 62.51 | 70.42 | 72.06 | 0.00% | 0.00% | Trần CPU BCrypt cost=10 (giữ nguyên bảo mật) |
| **B4** Cart Ops | 766.86 | 558.30 | 18.29 | 133.51 | 2.75% | 2.78% | **Đánh đổi `OD-03`**: 100 VUs tuần tự trên 3 user; 2.78% = chọn ngẫu nhiên trúng món 12 `INACTIVE` |
| **B5** Order List | 740.19 | 744.58 | 17.40 | 16.75 | 0.00% | 0.00% | Loại bỏ N+1 xuống 3 `Com_select` |
| **B6** Checkout Race | 165.76 | 157.20 | 12.86 | 17.15 | 47.55% | 47.78% | Pha 1: 1 Deadlock 500; Pha 2: **0 `5xx`**, 2,986 `409`, 32 `400` |
| **B7** Mixed Workload | 1,346.54 | 1,256.27 | 66.34 | 80.95 | 0.00% | 0.00% | Đạt mọi ngưỡng với 0% lỗi |

### 7.3. Đối chứng trên Kaggle CPU ngày 09/12/2026

Hai pha chạy tuần tự trên cùng máy Intel Xeon 2.20 GHz (4 vCPU, 31.35 GiB RAM) với MySQL 8.0.46, Java 21 và k6 v0.56.0. Bảng trích từ [đối chứng Kaggle ngày 09/12/2026](../../kaggle/results/phase2-final-kaggle/README.md). Mỗi ô ghi **Pha 1 → Pha 2**.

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

Mã 99 cho biết có ngưỡng bị vượt. Pha 2 vượt ngưỡng độ trễ ở B0, B1 và B4. B3 chỉ đánh giá tỷ lệ lỗi. B6 không đặt ngưỡng k6.

**Hiệu năng đọc.** B5 giảm từ 7 xuống 3 SELECT/request khi trả về 5 đơn. P95 giảm 14.4% và RPS tăng 5.8%. B1 và B2 có P95 cao hơn ở Pha 2. B7 đạt ngưỡng P99 dưới 2,500 ms dù P95 tăng.

**Chi phí đồng thời.** B4 ghi nhận 1 request lỗi ở Pha 1 và 0 ở Pha 2, nhưng thông lượng giảm 60.7% khi tối đa 100 VU dùng chung 3 tài khoản. Trong B6, số đơn thành công giảm từ 186 xuống 156, số phản hồi 5xx khi đặt đơn giảm từ 22 xuống 0. Tồn cuối cộng số suất đã bán giảm từ 286 xuống đúng 275 suất ban đầu. Tổng thời gian chờ khóa dòng tăng từ 7,961 lên 103,378 ms. Cần đo thêm với nhiều tài khoản độc lập để đánh giá mức ảnh hưởng trong điều kiện tải khác.

---

## Chương 8 (Mục H và I): Kết luận, giới hạn còn lại & lộ trình phát triển

### 8.1. Kết luận
Pha 2 giữ kiến trúc phân tầng và 18 endpoint, bổ sung Flyway, kiểm soát đồng thời và truy vết bằng `X-Correlation-Id`. Trong lần đo này, hệ thống bảo toàn tồn kho và giảm số truy vấn đọc đơn. Chi phí là thời gian chờ khóa tăng và thông lượng giỏ hàng giảm. Ưu tiên tiếp theo là đo thời gian giữ khóa khi sửa giỏ và đặt đơn, đồng thời duy trì kiểm tra bảo toàn kho.

### 8.2. Giới hạn còn lại & Hướng phát triển tiếp theo
1. **Triển khai `Idempotency-Key` cho `POST /api/orders` (`IMP-13`):** Cần thiết kế bảng `idempotency_records` (khóa duy nhất `(user_id, idempotency_key)` + payload hash + response snapshot + TTL) để hỗ trợ replay chính xác `201 Created` khi client gặp timeout mạng, thay thế giới hạn `400 EMPTY_CART` hiện tại.
2. **Tối ưu đọc & Tìm kiếm khi dữ liệu tăng trưởng:** Nếu lưu lượng đọc thực đơn (`GET /api/foods`) hoặc tìm kiếm (`GET /api/foods/search` đang dùng `LOWER(...) LIKE '%keyword%'`) tăng cao ở quy mô lớn, có thể cân nhắc bổ sung tầng cache ứng dụng (Caffeine/Redis với invalidation khi cập nhật món), MySQL Full-Text/ngram hoặc cơ chế read-replica để giảm tải cho node MySQL ghi.
3. **Tài nguyên xác thực và bảo mật.** B3 Pha 2 đạt khoảng 63 RPS trên máy local và 21.72 RPS trên Kaggle. Cần đo CPU và hàng đợi trước khi quyết định tách dịch vụ xác thực. Theo [báo cáo bảo mật](../security-report.md), cần rà soát CSP, phạm vi truy cập Swagger UI và phiên bản thư viện được phục vụ.
