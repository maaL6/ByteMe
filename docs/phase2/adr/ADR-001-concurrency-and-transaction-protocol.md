# ADR-001: Giao thức đồng thời, khóa dữ liệu và ranh giới giao dịch (Concurrency & Transaction Protocol)

## 1. Title & Metadata

| Thuộc tính | Giá trị |
| :--- | :--- |
| **Mã ADR** | `ADR-001` |
| **Tiêu đề** | Giao thức Đồng thời, Khóa Dữ liệu và Ranh giới Giao dịch cho Tồn kho (`Food`), Giỏ hàng (`Cart`) và Đơn hàng (`Order`) |
| **Tác giả / Vai trò** | Principal Software Architect & Independent Senior Reviewer |
| **Ngày tạo** | `2026-11-16` |
| **Trạng thái** | `ACCEPTED` (Chốt theo thẩm quyền Cổng G0 cho `OD-01`, `OD-03`, `OD-04`) |
| **Quyết định liên quan** | `OD-01`, `OD-03`, `OD-04` |
| **Nhiệm vụ Backlog** | `IMP-03`, `IMP-04`, `IMP-05`, `IMP-07` |
| **Kiến trúc áp dụng** | Layered Monolith (Spring Boot 3.5.16 + Spring Data JPA / Hibernate + MySQL 8.4 InnoDB) |

---

## 2. Context (Ngữ cảnh & Vấn đề)

Kiểm toán mã nguồn Pha 1 (baseline commit `510f6415b6af535ceec77213f0b0c7d5082123f7`) và kết quả chạy thực nghiệm trên MySQL 8.4 (`docs/phase2/concurrency-baseline-report.md`, `src/test/java/org/example/Phase1ConcurrencyProbe.java`) đã xác nhận 4 lỗ hổng đồng thời mức **P0**:

1. **Bán vượt tồn kho & Mất cập nhật tồn kho (`OD-01`, `F-01`, `F-02`):**
   - `FoodService.reserveStock()` (`src/main/java/org/example/service/FoodService.java#L117-L125`) đọc `Food` qua `findById`, kiểm tra `food.getStockQuantity() < quantity` trong JVM memory rồi trừ và để Hibernate flush khi commit. Thực thể `Food` (`src/main/java/org/example/entity/Food.java`) không có `@Version`.
   - Trong `OrderService.create()` (`src/main/java/org/example/service/OrderService.java#L55-L67`), vòng lặp `cart.forEach(...)` trừ kho theo thứ tự phần tử trong giỏ (không sắp xếp theo `foodId ASC`), tạo `OrderItem`, gọi `orders.save(order)`, rồi gọi `cartService.clearCart(customerId)` (trong đó `CartRepository.saveChanges(cart)` gọi `saveAndFlush(cart)`). Khi chèn `order_items`, InnoDB đặt Foreign Key **Shared Lock (S-Lock)** trên dòng cha `foods`, sau đó khi flush `UPDATE foods` lại yêu cầu **Exclusive Lock (X-Lock)**, tạo chu trình nâng cấp khóa dẫn đến **MySQL Deadlock Error 1213** (tái hiện trong `C01 Part B` và 5/5 lần đảo thứ tự món trong `C07`; kịch bản tải `B6` ghi nhận tỷ lệ lỗi 47.55%).

2. **Tranh chấp giỏ hàng, Double Checkout & First-Cart Creation Race (`OD-03`, `F-03`, `F-06`):**
   - `CartService.addToCart()`, `updateCartItem()`, `removeCartItem()`, `clearCart()` (`src/main/java/org/example/service/CartService.java#L36-L107`) đọc-sửa-ghi `CartItem` trong bộ nhớ không có khóa hàng tuần tự. Thử nghiệm `C10` (5 luồng `+1` từ `quantity=1`) kết thúc với `quantity=2` (mất 4 cập nhật).
   - `GET /api/cart` (`CartService.getCart()`) không tạo dòng trong bảng `carts`. Khi khách hàng chưa có giỏ gửi nhiều request `POST /api/cart/items` đồng thời, các luồng cùng thấy `findByUserId` rỗng và cùng `INSERT INTO carts`, gây xung đột khóa duy nhất `uq_carts_user` (`src/main/resources/db/schema.sql#L66`).
   - `CartService.getItemsForCheckout()` (`src/main/java/org/example/service/CartService.java#L93-L99`) là `@Transactional(readOnly = true)` không khóa dữ liệu, dẫn đến tranh chấp với `clearCart` khi hai request `POST /api/orders` chạy song song trên cùng giỏ (`C02` văng `CannotAcquireLockException` / Deadlock 1213) hoặc khi `addToCart`/`updateCartItem` chạy xen vào lúc checkout (`C06`).

3. **Hủy đơn trùng lặp & Hoàn kho nhiều lần / Tranh chấp chuyển trạng thái (`OD-04`, `F-04`):**
   - `OrderService.cancel()` và `OrderService.updateStatus()` (`src/main/java/org/example/service/OrderService.java#L96-L149`) kiểm tra `order.getStatus() != OrderStatus.PENDING` hoặc `canMove(order, next)` trong JVM memory rồi gọi `foodService.releaseStock()` theo thứ tự `order.getItems()`.
   - Hai luồng hủy cùng đơn `PENDING` (`C03`) cùng vượt qua kiểm tra bộ nhớ, cùng trả HTTP 200 và cùng thực hiện hoàn kho; luồng `confirm()` của Employee chạy đua với `cancel()` của Customer (`C04`) cùng báo thành công với kết quả trạng thái mâu thuẫn.

4. **Thiếu chuẩn hóa ánh xạ ngoại lệ đồng thời và ràng buộc ArchUnit (`F-07`):**
   - `GlobalErrors` (`src/main/java/org/example/common/GlobalErrors.java#L66-L70`) chỉ bắt trực tiếp `PessimisticLockingFailureException` (trả 409 `CONCURRENT_UPDATE`) và `DataIntegrityViolationException` (trả 409 `CONFLICT`). Nếu deadlock/lock-wait timeout hoặc optimistic lock failure xảy ra tại pha commit và bị bọc trong `TransactionSystemException` hoặc `OptimisticLockingFailureException` / `ConcurrencyFailureException`, handler rơi xuống `Exception.class` và trả **HTTP 500 `INTERNAL_ERROR`**.
   - Đồng thời, `ArchitectureTest` (`src/test/java/org/example/ArchitectureTest.java#L17-L34`) cấm tầng `..service..` import `jakarta.persistence..`, `org.hibernate..`, `org.springframework.data..`, `java.sql..` hoặc gọi trực tiếp phương thức của `JpaRepository` (`flush`, `saveAndFlush`). Mọi cơ chế đồng bộ `EntityManager` hoặc khóa ORM phải được đóng gói trong tầng `..repository..`.

---

## 3. Options Considered (Các phương án xem xét)

### 3.1. Cho trừ/hoàn kho `Food` (`OD-01`)
- **Phương án 1A: Pessimistic Lock (`SELECT ... FOR UPDATE`) trên `foods` + trừ trong Java:**
  Khóa dòng `foods` trước khi kiểm tra `stockQuantity >= qty` trong Java rồi `save`.
- **Phương án 1B: Atomic Conditional SQL Update + tăng `version` đồng bộ + đồng bộ Persistence Context đơn thực thể (Được chọn):**
  Thực thi trực tiếp câu lệnh `UPDATE foods SET stock_quantity = stock_quantity - :qty, version = version + 1, updated_at = UTC_TIMESTAMP(6) WHERE id = :id AND stock_quantity >= :qty AND status = 'ACTIVE'` (và `stock_quantity + :qty` khi hoàn kho), kiểm tra `affectedRows`, kết hợp DTO projection hoặc làm mới có chọn lọc đơn thực thể trong `FoodRepository`.
- **Phương án 1C: Optimistic Locking thuần túy (`@Version` + retry loop ở Service):**
  Đọc `Food`, trừ trong Java, bắt `OptimisticLockingFailureException` và retry nhiều vòng.

### 3.2. Cho đồng bộ hóa Giỏ hàng & Checkout (`OD-03`)
- **Phương án 2A: Khóa trên bảng `carts` + bắt `DataIntegrityViolationException` retry cho First-Cart:**
  Dùng `SELECT ... FOR UPDATE` trên `carts`; nếu chưa có dòng `carts` thì thử insert và retry trong transaction mới khi đụng `uq_carts_user`.
- **Phương án 2B: Lock Anchor trên bảng `users` (`SELECT ... FOR UPDATE`) làm SQL đầu tiên của transaction (Được chọn):**
  Thực hiện `findByIdForUpdate(userId)` trên `users` làm câu lệnh SQL đầu tiên trong mọi thao tác ghi giỏ hàng và đầu `OrderService.create()`.
- **Phương án 2C: Optimistic `@Version` trên `Cart`/`CartItem` và trả 409 khi đụng:**
  Không khóa tuần tự, để hai tab thêm món cùng lúc tự động fail một request với HTTP 409.

### 3.3. Cho chuyển trạng thái đơn hàng & hoàn kho (`OD-04`)
- **Phương án 3A: Pessimistic Lock (`SELECT ... FOR UPDATE`) trên `orders` trước khi kiểm tra `canMove()`:**
  Khóa dòng `orders` trước khi đọc trạng thái và chuyển trạng thái.
- **Phương án 3B: Conditional State Transition Update trên `orders` gắn quyền `releaseStock` vào `affectedRows == 1` (Được chọn):**
  Kiểm tra tồn tại/quyền sở hữu/hợp lệ chuyển đổi, sau đó thực hiện `UPDATE orders ... WHERE id = :orderId AND status IN (:allowedStatuses) AND version = :expectedVersion`, chỉ gọi `releaseStock` khi `affectedRows == 1`.
- **Phương án 3C: Chỉ dựa vào `@Version` flush cuối transaction:**
  Không dùng conditional `WHERE status IN (...)` trong SQL, chỉ gán `order.setStatus(CANCELLED)` và chờ commit.

---

## 4. Trade-off Analysis (Phân tích đánh đổi)

| Tiêu chí | Phương án được chọn (`1B + 2B + 3B`) | Phương án thay thế (`1A/1C + 2A/2C + 3A/3C`) |
| :--- | :--- | :--- |
| **Thời gian giữ khóa trên `foods`** | Ngắn nhất (chỉ giữ X-lock trong câu `UPDATE` đơn lẻ cho đến commit; không giữ khóa qua bước đọc/validate). | `1A` giữ X-lock sớm hơn từ lúc `SELECT FOR UPDATE`; `1C` gây bão retry và waste CPU khi hot-food contention (`B7`). |
| **Quản lý JPA Persistence Context** | Tránh được `clearAutomatically = true` (vốn xóa sạch L1 cache làm detached `Cart`/`Order`/`User`), nhưng đòi hỏi `FoodRepository` chủ động flush pending writes trước bulk update và tránh đọc stale entity. | `1A` đơn giản hơn về L1 cache nhưng giữ khóa lâu hơn và vẫn cần xếp thứ tự `foodId ASC`. |
| **Xử lý First-Cart Creation Race** | `2B` ngăn được xung đột tạo giỏ đầu tiên vì dòng `users` luôn tồn tại trước khi khách thao tác giỏ; tránh làm nhiễm bẩn Hibernate Session bằng `DataIntegrityViolationException`. | `2A` không khóa được dòng chưa tồn tại; `DataIntegrityViolationException` làm hỏng transaction hiện hành của Hibernate, buộc tách `REQUIRES_NEW` phức tạp. `2C` làm trải nghiệm người dùng kém (409 khi bấm nhanh "+" 2 lần). |
| **Độ nhạy với `REPEATABLE READ` (InnoDB)** | Vì `findByIdForUpdate(userId)` là **câu SQL đầu tiên** của transaction, mọi `SELECT` tiếp theo mới thiết lập snapshot sau khi đã nắm lock. Nếu đặt sai thứ tự (đọc trước khi lock), snapshot MVCC bị cũ và gây lost update ngầm. | Các phương án không khóa đầu transaction hoặc đọc `Cart` trước khi lock đều dính bẫy snapshot cũ dưới `REPEATABLE READ`. |
| **Hiệu năng đa người dùng vs đơn người dùng** | Các user khác nhau khóa các dòng `users` khác nhau $\to$ **0 tranh chấp chéo**. Chỉ các request đồng thời của *cùng 1 user* mới xếp hàng tuần tự, bị giới hạn bởi `innodb_lock_wait_timeout`. | Không có contention nếu không khóa (`2C`), nhưng mất tính tích lũy `POST /api/cart/items` (`INV-06`). |
| **Độ an toàn hoàn kho (`OD-04`)** | `3B` gắn chặt `affectedRows == 1` với quyền gọi `releaseStock` trong cùng `@Transactional`. Kể cả không cần giữ lock đọc lâu, không bao giờ hai luồng cùng vượt qua `UPDATE` trên cùng một dòng `orders`. | `3C` không có `affectedRows` gate dễ bị bug gọi `releaseStock` trước khi flush `@Version` (dù rollback, dễ nhầm khi refactor hoặc dùng native query). |

---

## 5. Decision (Quyết định được chọn)

Chốt phê duyệt đồng thời `OD-01`, `OD-03`, `OD-04` như sau:

### 5.1. `OD-01`: Atomic Conditional SQL Update cho `Food` & Quản lý Persistence Context
1. **Trừ kho (`reserveStock`) bằng Atomic Conditional Update:**
   ```sql
   UPDATE foods
   SET stock_quantity = stock_quantity - :qty,
       version = version + 1,
       updated_at = UTC_TIMESTAMP(6)
   WHERE id = :id AND stock_quantity >= :qty AND status = 'ACTIVE'
   ```
   - Nếu `affectedRows == 1`: trừ kho thành công.
   - Nếu `affectedRows == 0`: thực hiện truy vấn khóa đọc (`findByIdForUpdate`) thay vì đọc snapshot cũ dưới `REPEATABLE READ` để chẩn đoán chính xác nguyên nhân thất bại đồng thời theo contract Pha 1 (đồng thời luôn gọi `PersistenceContextSync.refreshIfManaged` trong `FoodRepositoryImpl`):
     - Không tồn tại `id` $\to$ HTTP 404 `FOOD_NOT_FOUND`
     - `status != 'ACTIVE'` $\to$ HTTP 409 `FOOD_UNAVAILABLE` (kèm tên món, ví dụ Admin vừa deactivate món song song với checkout)
     - Còn lại (`stock_quantity < qty`) $\to$ HTTP 409 `INSUFFICIENT_STOCK` (kèm tên món)
2. **Hoàn kho (`releaseStock`) bằng Atomic SQL Update:**
   ```sql
   UPDATE foods
   SET stock_quantity = stock_quantity + :qty,
       version = version + 1,
       updated_at = UTC_TIMESTAMP(6)
   WHERE id = :id
   ```
   - Nếu `affectedRows == 0` $\to$ HTTP 404 `FOOD_NOT_FOUND`. Cho phép hoàn kho kể cả khi món đã bị Admin chuyển sang `INACTIVE` (giữ nguyên rule trong `FoodServiceTest#releaseStockRestoresEvenForInactiveFood`).
3. **Đồng bộ `version` trên mọi đường ghi `Food`:**
   - `createFood` / `updateFood` / `deleteFood`: Entity `Food` mang `@Version`, tự động kiểm tra và tăng `version` qua JPA; mọi câu SQL `@Modifying` (`reserveStock`, `releaseStock`, hoặc soft-delete nếu dùng query) bắt buộc có `version = version + 1` và `updated_at = UTC_TIMESTAMP(6)`.
4. **Phối hợp JPA Persistence Context đơn thực thể trong `FoodRepository`:**
   - **Cấm dùng `@Modifying(clearAutomatically = true)` đại trà** vì lệnh này xóa toàn bộ 1st-level cache của `EntityManager`, làm detached các entity `Cart`, `CartItem`, `Order`, `User` đang được quản lý trong cùng `@Transactional`.
   - Đóng gói logic đồng bộ Persistence Context trong tầng `repository` (tuân thủ `ArchitectureTest`):
     1. `flush()` các thay đổi pending trước khi chạy `@Modifying` SQL update (nếu có thay đổi chưa xả).
     2. Lấy metadata phục vụ snapshot (`id`, `name`, `price`, `stockQuantity`, `status`) bằng **DTO projection** (không nạp thực thể `Food` vào L1 cache) hoặc chỉ kiểm tra/refresh riêng thực thể `Food` đó nếu `EntityManager.contains(food)` đang true. Không xóa trắng toàn bộ `EntityManager`.
5. **Thứ tự khóa `foodId ASC` nhưng giữ nguyên thứ tự `OrderDto.items`:**
   - Trong `OrderService.create()`, danh sách `(foodId, quantity)` từ giỏ hàng được giữ nguyên thứ tự chèn của giỏ hàng để dựng `OrderDto.items` / `order.getItems()` theo đúng hành vi Pha 1, **nhưng** thao tác gọi `foodService.reserveStock(foodId, quantity)` phải lặp theo thứ tự **`foodId ASC`**.
   - Trong `OrderService.cancel()` / `updateStatus(... CANCELLED)`, thao tác gọi `foodService.releaseStock(item.getFoodId(), item.getQuantity())` phải sắp xếp theo **`foodId ASC`**.
   - **Ghi nhận chủ đích cập nhật Unit Test (`OrderServiceTest`):**
     - `OrderServiceTest#checkoutUsesServerPricesInCartOrderAndClearsCartLast` (dòng 71, verify sequence ở dòng 96 đến 101) hiện mock giỏ `{5L: 1, 1L: 2}` và kỳ vọng `reserveStock(5, 1)` trước `reserveStock(1, 2)`. Trong `IMP-03`, kỳ vọng thứ tự gọi `reserveStock` sẽ được cập nhật có chủ đích thành `reserveStock(1, 2)` trước `reserveStock(5, 1)`, trong khi assertion dòng 92 (`List.of(5L, 1L)` cho `result.items()`) được **bảo toàn nguyên vẹn**.
     - `OrderServiceTest#customerCanOnlyCancelPendingAndStockIsRestoredOnceInItemOrder` (dòng 239, verify sequence ở dòng 250 đến 253) hiện thêm item `7L`, `1L`, `3L` và kỳ vọng `releaseStock` theo thứ tự `7 -> 1 -> 3`. Trong `IMP-05`, kỳ vọng thứ tự gọi `releaseStock` sẽ được cập nhật có chủ đích thành **`1 -> 3 -> 7` (`foodId ASC`)**.

### 5.2. `OD-03`: Lock Anchor trên `users` & Thứ tự Khóa Toàn Cục (Global Lock DAG)
1. **Lock Anchor tại `UserRepository`:**
   Bổ sung phương thức khóa bi quan trên `users` (ví dụ `findByIdForUpdate(Long id)` với `@Lock(LockModeType.PESSIMISTIC_WRITE)` hoặc native `SELECT id FROM users WHERE id = :id FOR UPDATE`).
2. **Bắt buộc là câu lệnh SQL ĐẦU TIÊN trong Transaction:**
   Các phương thức sau phải gọi lock anchor trên `users(userId)` **ngay khi bắt đầu transaction, trước bất kỳ lệnh `SELECT` nào trên `carts`, `cart_items`, `foods` hay `orders`**:
   - `CartService.addToCart(userId, request)`
   - `CartService.updateCartItem(userId, cartItemId, request)`
   - `CartService.removeCartItem(userId, cartItemId)`
   - `CartService.clearCart(userId)`
   - `CartService.getItemsForCheckout(userId)` (bỏ `readOnly = true` để chạy chung trong RW transaction của `OrderService.create`, gọi ngay sau `applyOrderTypeRules(request)` vốn chưa chạm DB).
   - **Lý do bắt buộc dưới MySQL InnoDB `REPEATABLE READ`:** InnoDB thiết lập consistent read snapshot ở lần đọc non-locking đầu tiên trong transaction. Nếu đọc `carts` trước khi khóa `users`, snapshot đã bị đóng băng ở thời điểm trước khi luồng khác nhả khóa; khi nhận được khóa, luồng sau sẽ đọc dữ liệu cũ từ snapshot cũ và gây lost update. Khóa `users` đầu tiên buộc luồng sau chờ trước khi snapshot của nó được tạo.
3. **Xử lý đồng bộ C02, C06, C10 và First-Cart Race:**
   - **First-Cart Creation Race:** Hai `addToCart` đồng thời cho user mới tuần tự hóa trên `users`; luồng 1 tạo `carts`, commit; luồng 2 nhận khóa `users`, đọc thấy `carts` đã tồn tại, tránh vi phạm `uq_carts_user`.
   - **C10 (Cart Lost Update):** 5 luồng `addToCart(+1)` của cùng user chạy tuần tự, cộng dồn chính xác (`1 + 5 = 6`).
   - **C02 (Double Checkout):** Hai `OrderService.create` của cùng user tuần tự hóa trên `users`; luồng 1 checkout và xóa giỏ; luồng 2 nhận khóa, đọc giỏ rỗng và ném `400 EMPTY_CART` sạch sẽ, không trùng đơn và không Deadlock 1213.
   - **C06 (Cart Mutation vs Checkout):** Mọi thêm/sửa/xóa giỏ và checkout của cùng user được tuần tự hóa nhất quán.
4. **Phân tích Khóa ngoại (FK Locking) & Chứng minh Đồ thị Khóa Có Hướng Không Chu Trình (DAG):**
   - `carts.user_id` (`fk_carts_user`) và `orders.user_id` (`fk_orders_user`) đều tham chiếu `users.id`. Khi chèn vào `carts` hoặc `orders`, InnoDB đặt FK S-lock trên `users(userId)`. Do transaction **đã nắm X-lock trên `users(userId)` từ đầu**, S-lock được bao hàm tức thì (no S$\to$X lock upgrade deadlock).
   - `LoginService.login` (`src/main/java/org/example/service/LoginService.java#L27`) gọi `AccountRepository.findCredentialByEmail` là plain non-locking MVCC `SELECT`, không xin khóa và không bị chặn bởi lock anchor trên `users`.
   - `Register` chèn một bản ghi `users` mới với `id` tự tăng mới, không tranh chấp khóa với các user đang hoạt động.
   - **Thứ tự khóa DAG chuẩn hóa toàn hệ thống:**
     $$\text{users (by userId)} \longrightarrow \text{orders (existing orderId)} \longrightarrow \text{foods (by foodId ASC)} \longrightarrow \text{orders / order\_items (new insert)}$$
     (Mỗi đường dẫn nghiệp vụ chỉ đi theo một chiều trên DAG: Checkout đi `users -> foods (ASC) -> orders (new)`; Cart mutation đi `users -> carts/cart_items`; Cancel đi `orders (existing) -> foods (ASC)`). Không có transaction nào giữ khóa `foods` hoặc `orders` rồi mới quay lại xin khóa `users`.
5. **Bác bỏ tuyên bố "Zero Deadlock" & Quy tắc Ánh xạ Lỗi Tranh chấp (`GlobalErrors`):**
   - Hệ thống **không** tuyên bố "zero deadlock" dưới mọi tình huống tải hỗn hợp (ví dụ index/gap locks, lock-wait timeout khi 1 user gửi hàng trăm request dồn dập cùng lúc). Tiêu chuẩn nghiệm thu là **zero data corruption + bounded contention handling**.
   - `GlobalErrors` phải xử lý đầy đủ ngoại lệ tranh chấp khi thực thi và khi commit:
     - Bắt `ConcurrencyFailureException` (bao gồm `PessimisticLockingFailureException`, `CannotAcquireLockException`, `LockTimeoutException`, `OptimisticLockingFailureException`) $\to$ HTTP `409 CONFLICT` (`CONCURRENT_UPDATE` hoặc `CONCURRENCY_CONFLICT` tùy loại xung đột, thống nhất chuẩn `ApiError` với thông điệp trung lập, không lộ thông tin nội bộ).
     - Bắt `TransactionSystemException`: **chỉ** ánh xạ sang HTTP `409` khi duyệt chuỗi `getCause()` xác nhận nguyên nhân gốc là xung đột đồng thời/khóa/optimistic lock/MySQL Error `1213` (Deadlock) hoặc `1205` (Lock wait timeout). Tránh ép tùy tiện mọi `TransactionSystemException` (như lỗi JPA validation `ConstraintViolationException` hay lỗi hệ thống khác) thành 409; các lỗi không phải tranh chấp vẫn phải trả 500 hoặc mã lỗi phù hợp.

### 5.3. `OD-04`: Conditional State Transition trên `orders` & Hoàn kho Đúng Một Lần
1. **Phân quyền & Ma trận trạng thái giữ nguyên Pha 1:**
   - `Customer`: chỉ được hủy đơn thuộc sở hữu của mình khi `status == PENDING` (`PENDING -> CANCELLED`). Mọi trạng thái khác (`CONFIRMED`, `PROCESSING`, `SHIPPING`, `COMPLETED`, `CANCELLED`) trả về `409 INVALID_ORDER_TRANSITION`.
   - `Employee`: chỉ được hủy khi `status IN (PENDING, CONFIRMED, PROCESSING)`. Không được hủy đơn `SHIPPING`, `COMPLETED`, `CANCELLED`. Giữ nguyên toàn bộ cạnh chuyển trạng thái `canMove()` của Pha 1.
2. **Conditional Atomic Update & Cổng `affectedRows == 1`:**
   - Bước 1: Đọc `Order` để kiểm tra `ORDER_NOT_FOUND` (404), quyền sở hữu `FORBIDDEN` (403, với Customer), và tính hợp lệ của bước chuyển theo `canMove()` / role (`409 INVALID_ORDER_TRANSITION`), đồng thời lấy `expectedVersion` và danh sách `items`.
   - Bước 2: Thực thi câu lệnh cập nhật có điều kiện nguyên tử trong `OrderRepository`:
     - Khi chuyển sang `CANCELLED`:
       ```sql
       UPDATE orders
       SET status = 'CANCELLED',
           cancelled_at = :now,
           version = version + 1,
           updated_at = :now
       WHERE id = :orderId
         AND status IN (:allowedStatuses)
         AND version = :expectedVersion
       ```
     - Khi chuyển sang `CONFIRMED` / `PROCESSING` / `SHIPPING` / `COMPLETED`: dùng điều kiện `WHERE id = :orderId AND status = :expectedStatus AND version = :expectedVersion` tương ứng (ghi nhận `confirmed_by`/`confirmed_at` khi `CONFIRMED`, `completed_at` khi `COMPLETED`).
   - Bước 3: Kiểm tra `affectedRows`:
     - Nếu `affectedRows == 0`: Một giao dịch cạnh tranh vừa đổi trạng thái/version trước đó $\to$ **KHÔNG gọi `releaseStock`**, ném ngay `BusinessException.conflict("INVALID_ORDER_TRANSITION", ...)` (HTTP 409).
     - Nếu `affectedRows == 1` và trạng thái đích là `CANCELLED`: sắp xếp `order.getItems()` theo **`foodId ASC`** và gọi `foodService.releaseStock(item.getFoodId(), item.getQuantity())` trong cùng `@Transactional`. Nếu bất kỳ lần `releaseStock` nào ném lỗi, toàn bộ transaction rollback (trạng thái `orders` không đổi, kho không tăng).
3. **Bảo toàn Audit Trail:**
   - Khi Employee hủy đơn đã `CONFIRMED` hoặc `PROCESSING`, câu lệnh `UPDATE` **không** ghi đè hay xóa `confirmed_by` và `confirmed_at`; chỉ cập nhật `status = 'CANCELLED'`, `cancelled_at = :now`, `version = version + 1`, `updated_at = :now`.
4. **Đồng bộ `Order` DTO trả về (`OrderDto.withTransition`):**
   - Sau conditional `UPDATE` trên bảng `orders`, `OrderService` gọi phương thức instance `OrderDto.fromEntity(order).withTransition(nextStatus, nextConfirmedBy, nextConfirmedAt, nextCancelledAt, nextCompletedAt, nextUpdatedAt)` để dựng DTO trả về với trạng thái/dấu thời gian vừa chuyển tiếp mà không phụ thuộc truy vấn lại entity sau bulk `UPDATE` (lưu ý `OrderDto` hiện có 18 trường và không xuất trường `version`).

---

## 6. Consequences (Hệ quả)

### 6.1. Tác động tích cực
- Ngăn chặn bán vượt tồn kho (`INV-01`, `INV-02`), lost update trong giỏ hàng (`INV-06`), race tạo giỏ đầu tiên (`uq_carts_user`), double checkout (`INV-07`), hoàn kho hai lần (`INV-04`), và deadlock đảo thứ tự món (`C07`).
- Chuyển các ngoại lệ deadlock/lock-timeout/optimistic-lock hợp lệ sang HTTP 409 với thông điệp domain trung lập trong `ApiError` thay vì HTTP 500 hay rò rỉ chuỗi SQL.
- Bảo toàn kiến trúc Layered Monolith và ranh giới `ArchitectureTest` (`service` không phụ thuộc `jakarta.persistence` / `JpaRepository.flush`).

### 6.2. Tác động đánh đổi / tiêu cực có kiểm soát
- Các thao tác đồng thời trên *cùng một user* (spam thêm giỏ/checkout) sẽ xếp hàng tuần tự trên khóa dòng `users` và có thể gặp `LockTimeoutException` (HTTP 409) nếu vượt `innodb_lock_wait_timeout`.
- Cần thêm cột `version` trên `foods`, `orders`, `cart_items` thông qua Flyway migration (`ADR-003`).
- Hai test thứ tự gọi mock trong `OrderServiceTest` (dòng 71 và dòng 239/250) phải được cập nhật kỳ vọng sang `foodId ASC` (đã chứng minh lý do ở Mục 5.1).

### 6.3. Các file dự kiến bị ảnh hưởng
- `src/main/java/org/example/entity/Food.java`, `Order.java`, `CartItem.java`
- `src/main/java/org/example/repository/UserRepository.java`, `FoodRepository.java`, `CartRepository.java`, `OrderRepository.java`
- `src/main/java/org/example/service/FoodService.java`, `CartService.java`, `OrderService.java`
- `src/main/java/org/example/common/GlobalErrors.java`
- `src/test/java/org/example/OrderServiceTest.java`, `FoodServiceTest.java`, và bộ test mới `ConcurrencyCorrectnessTests.java` (`IMP-02`).

---

## 7. Rollback Plan (Kế hoạch hoàn tác)

Nếu giao thức khóa mới phát sinh hồi quy chức năng hoặc tranh chấp khóa ngoài dự kiến:
1. **Mã nguồn:** Đảo ngược commit của từng task (`IMP-03`, `IMP-04`, `IMP-05`, `IMP-07`) về mốc tag ổn định trước đó trên nhánh `TungBeng` (hoặc khôi phục từng lớp `Service`/`Repository` không làm thay đổi API endpoint).
2. **Dữ liệu/Schema:** Các cột `version` bổ sung ở `V2` có giá trị `DEFAULT 0` và tương thích ngược với code Pha 1 nếu bỏ annotation `@Version` trong entity; không cần hạ schema khẩn cấp trừ khi phải rollback `V2` theo `ADR-003`.
3. **Kiểm chứng sau hoàn tác:** Chạy lại toàn bộ 90 tests hồi quy Pha 1 (`./mvnw test`).

---

## 8. Related Requirements (Yêu cầu & Bất biến liên quan)

- **Yêu cầu Pha 2:** `REQ-P0-01` (Atomic Inventory Reservation), `REQ-P0-02` (Cart Concurrency & First-Cart Race), `REQ-P0-03` (Order Lifecycle & Single Refund), `REQ-P0-05` (Concurrency Error Handling).
- **Bất biến nghiệp vụ:** `INV-01` ($stock \ge 0$), `INV-02` (No Overselling), `INV-03` (Atomic Checkout Rollback), `INV-04` (Single Cancellation Refund), `INV-05` (Valid State Machine), `INV-06` (No Cart Lost Update), `INV-07` (Single Checkout per Cart Snapshot), `INV-08` (Ownership & RBAC), `INV-10` (Clean Rollback + 409 Contract), `INV-11` (Audit Trail).
- **Tài liệu triển khai chi tiết:** xem [Báo cáo triển khai Pha 2](../PHASE2_IMPLEMENTATION_REPORT.md) và các ADR `ADR-001` đến `ADR-004`.

---

## 9. Verification Strategy (Chiến lược kiểm chứng)

1. **Kiểm thử kiến trúc & hồi quy:**
   - `ArchitectureTest`: xác nhận `..service..` không vi phạm ranh giới Web/JPA/Hibernate và không gọi trực tiếp `JpaRepository.flush/saveAndFlush`.
   - `OrderServiceTest`, `FoodServiceTest`, và toàn bộ 90 baseline tests Pha 1 PASS sau khi cập nhật kỳ vọng `foodId ASC` có tài liệu hóa.
2. **Kiểm thử đồng thời tích cực trên MySQL 8.4 thật (`ConcurrencyCorrectnessTests`: `IMP-02`, `TC-01` đến `TC-18`):**
   - `TC-01`, `TC-02`: 50 đến 100 luồng đặt trùng 1 món tồn 10 $\to$ đúng 10 suất commit, 0 oversell, `stock_quantity == 0`.
   - `TC-03`, `TC-17`: Lỗi món thứ 2 / fault injection sau `reserveStock` $\to$ rollback đồng bộ kho, đơn, giỏ.
   - `TC-04`, `TC-10`, `TC-12`, `TC-13`: Double checkout cùng giỏ, 5 luồng `addToCart(+1)` cùng lúc (`1 -> 6`), 5 luồng tạo giỏ đầu tiên (`uq_carts_user` không lỗi 500), thêm giỏ song song checkout.
   - `TC-05`, `TC-06`, `TC-07`, `TC-08`, `TC-09`: 2 luồng cancel đơn `PENDING` (chỉ 1 thành công, hoàn kho 1 lần, luồng kia 409), confirm vs cancel race, Employee hủy `CONFIRMED` giữ nguyên `confirmed_by`/`confirmed_at`, Customer bị chặn 409 khi hủy `CONFIRMED`.
   - `TC-16`: Hai giỏ đảo ngược thứ tự món `(1, 2)` vs `(2, 1)` chạy đồng thời không Deadlock 1213.
   - `TC-18`: Unit/WebMvc test cho `GlobalErrors` với `OptimisticLockingFailureException`, `CannotAcquireLockException`, `TransactionSystemException` bọc deadlock (409) vs `TransactionSystemException` không phải concurrency (500).

---

## 10. Ghi chú đối chiếu mã nguồn `HEAD`

- Phương thức khóa người dùng thực tế trong mã nguồn là `UserRepository.lockIdForUpdate(Long id)` (các tài liệu đặc tả trước G0 từng gọi dự kiến là `findByIdForUpdate`).
- Trong `FoodRepositoryImpl`, `decrementStockAtomic` luôn gọi `PersistenceContextSync.refreshIfManaged` kể cả khi `updated == 0`, trong khi `incrementStockAtomic` chỉ gọi khi `updated > 0`.
- Bộ kiểm thử đồng thời được đặt tên `C01` đến `C13` trong `ConcurrencyCorrectnessTests` (13/13 PASS trên MySQL 8.4 ở `HEAD`), và `GlobalErrors` còn xử lý thêm nhánh `413 PAYLOAD_TOO_LARGE`, `428 VERSION_PRECONDITION_REQUIRED` và lỗi SQL `22xxx`/`23xxx`/`3819`.
