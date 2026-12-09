# BÁO CÁO PHẢN BIỆN KỸ THUẬT VÀ ĐỐI CHIẾU MÃ NGUỒN PHA 2 (JOINT SPECIFICATION REVIEW LOG)

- **Dự án:** ByteMe: Restaurant Ordering System Backend
- **Repository:** `Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project`
- **Nhánh:** `TungBeng`
- **Baseline Commit SHA:** `510f6415b6af535ceec77213f0b0c7d5082123f7` (`p1-frozen-for-phase2`)
- **Tài liệu thẩm định:** `docs/phase2/PHASE2_SPEC_REVIEW_V1.md` (Bản dự thảo của ChatGPT)
- **Tài liệu đặc tả gốc:** `docs/phase2/PHASE2_FINAL_REQUIREMENTS_AND_DESIGN_SPEC.md` và `docs/phase2/PHASE2_DEVELOPER_HANDOFF.md`
- **Người thực hiện phản biện:** Antigravity (Google DeepMind)
- **Ngày lập báo cáo:** 12/11/2026
> **Trạng thái:** `READY_FOR_APPROVAL` (Chờ Chủ dự án phê duyệt các quyết định mở tại Cổng G0)

---

## 1. TỔNG QUAN PHẠM VI THẨM ĐỊNH

Phiên làm việc này tập trung thẩm định, đối chiếu chéo và chuẩn hóa tài liệu đặc tả kỹ thuật Pha 2 mà **không can thiệp vào mã nguồn triển khai** (`src/main/`, `src/test/`, `pom.xml`, schema CSDL giữ nguyên 100%).

### Các nguồn tài liệu và mã nguồn đã đối chiếu trực tiếp:
1. **Dự thảo ChatGPT:** `docs/phase2/PHASE2_SPEC_REVIEW_V1.md`.
2. **Đặc tả Antigravity:** `docs/phase2/PHASE2_FINAL_REQUIREMENTS_AND_DESIGN_SPEC.md` và `docs/phase2/PHASE2_DEVELOPER_HANDOFF.md`.
3. **Báo cáo thực nghiệm cơ sở:**
   - `docs/phase2/concurrency-baseline-report.md` (Nhiệm vụ P2-02, 10 probes C01 đến C10).
   - `docs/phase2/performance-baseline-report.md` (Nhiệm vụ P2-03, 8 kịch bản B0 đến B7).
   - `docs/phase2/benchmark-methodology.md`.
   - `docs/phase2/00-handoff.md`.
4. **Mã nguồn thực tế Pha 1 tại commit `510f641`:**
   - `src/main/java/org/example/entity/OrderStatus.java`
   - `src/main/java/org/example/service/OrderService.java`
   - `src/main/java/org/example/service/FoodService.java`
   - `src/main/java/org/example/service/CartService.java`
   - `src/main/java/org/example/common/GlobalErrors.java`
   - `src/main/java/org/example/common/BusinessException.java`
   - `src/main/java/org/example/controller/FoodController.java`
   - `src/main/java/org/example/controller/CartController.java`
   - `src/main/java/org/example/controller/OrderController.java`
   - `src/main/java/org/example/controller/UserController.java`
   - `src/main/java/org/example/repository/OrderRepository.java`
   - `src/main/java/org/example/repository/FoodRepository.java`
   - `src/main/java/org/example/repository/CartRepository.java`
   - `src/main/java/org/example/entity/Order.java`
   - `src/main/java/org/example/entity/Food.java`
   - `src/main/java/org/example/entity/Cart.java`
   - `src/main/java/org/example/entity/CartItem.java`
   - `src/main/resources/db/schema.sql`
   - `src/main/resources/db/seed.sql`
   - `src/main/resources/application.yml`
   - `src/test/java/org/example/Phase1ConcurrencyProbe.java`

---

## 2. NHỮNG ĐIỂM CHATGPT PHÂN TÍCH CHÍNH XÁC (AGREED FINDINGS)

Bản dự thảo `PHASE2_SPEC_REVIEW_V1.md` của ChatGPT đã thể hiện tư duy phản biện kỹ thuật sắc sảo, vạch trần nhiều nhận định chủ quan và thiếu kiểm chứng trong các tài liệu đặc tả trước đó:

1. **State Machine Enum thực tế:**
   - *ChatGPT chỉ ra:* Trạng thái thực tế trong mã nguồn là `PENDING`, `CONFIRMED`, `PROCESSING`, `SHIPPING`, `COMPLETED`, `CANCELLED`, không phải `PREPARING` hay `DELIVERING`.
   - *Bằng chứng mã nguồn:* [`OrderStatus.java:3`](../../src/main/java/org/example/entity/OrderStatus.java#L3):
     ```java
     public enum OrderStatus { PENDING, CONFIRMED, PROCESSING, SHIPPING, COMPLETED, CANCELLED }
     ```

2. **Quyền Hủy Đơn: Customer vs Employee:**
   - *ChatGPT chỉ ra:* Customer chỉ được hủy đơn `PENDING`. Employee được phép hủy đơn ở các trạng thái `PENDING`, `CONFIRMED`, và `PROCESSING` theo ma trận chuyển dịch hiện hữu.
   - *Bằng chứng mã nguồn:* [`OrderService.java:97-130`](../../src/main/java/org/example/service/OrderService.java#L97-L130):
     - `cancel()` (cho Customer): `if (order.getStatus() != OrderStatus.PENDING) throw invalidTransition();`
     - `updateStatus()` gọi `canMove()` (cho Employee):
       ```java
       case PENDING -> next == OrderStatus.CONFIRMED || next == OrderStatus.CANCELLED;
       case CONFIRMED -> next == OrderStatus.PROCESSING || next == OrderStatus.CANCELLED;
       case PROCESSING -> next == OrderStatus.CANCELLED
               || (order.getOrderType() == OrderType.DINE_IN && next == OrderStatus.COMPLETED)
               || (order.getOrderType() == OrderType.DELIVERY && next == OrderStatus.SHIPPING);
       case SHIPPING -> next == OrderStatus.COMPLETED;
       case COMPLETED, CANCELLED -> false;
       ```
     - Employee hủy đơn `CONFIRMED` hoặc `PROCESSING` là **hoàn toàn hợp lệ theo nghiệp vụ**, không phải lỗi state machine.

3. **Tính chất lịch sử của `confirmedBy` / `confirmedAt`:**
   - *ChatGPT chỉ ra:* Khi một đơn hàng đã được Employee xác nhận rồi sau đó bị hủy (bởi Employee), các trường `confirmedBy` và `confirmedAt` được giữ nguyên làm vết kiểm toán lịch sử, không phải là "trạng thái lai tạp lỗi".
   - *Bằng chứng mã nguồn:* [`OrderService.java:132-148`](../../src/main/java/org/example/service/OrderService.java#L132-L148): `moveTo` chỉ set `cancelledAt` khi hủy, không xóa `confirmedBy`.

4. **`GET /api/cart` không tạo mới Cart trong CSDL:**
   - *ChatGPT chỉ ra:* Phương thức `getCart` chỉ trả về DTO rỗng trong bộ nhớ nếu user chưa có giỏ, không hề chèn dòng mới vào bảng `carts`.
   - *Bằng chứng mã nguồn:* [`CartService.java:29-33`](../../src/main/java/org/example/service/CartService.java#L29-L33):
     ```java
     @Transactional(readOnly = true)
     public CartDto getCart(long userId) {
         return cartRepository.findByUserId(userId)
                 .map(this::toCartDto)
                 .orElseGet(() -> new CartDto(null, userId, List.of()));
     }
     ```

5. **Phân biệt bản chất Forensic Probe vs Regression Tests:**
   - *ChatGPT chỉ ra:* `Phase1ConcurrencyProbe.java` là công cụ điều tra phục vụ việc **chứng minh lỗi tồn tại** (nhiều test chứa `assertTrue(violationDetected)`). Khi Pha 2 sửa lỗi xong, các probe này sẽ bị FAIL nếu giữ nguyên assertion. Không thể gán tiêu chí "chạy 10/10 probe cũ PASS là xong".
   - *Bằng chứng mã nguồn:* [`Phase1ConcurrencyProbe.java:233, 301, 378, 460, 536, 681`](../../src/test/java/org/example/Phase1ConcurrencyProbe.java#L233).

6. **Phân tích chính xác C01 và C02:**
   - *ChatGPT chỉ ra:* C01 ở tầng service chứng minh oversell, nhưng ở tầng end-to-end checkout thì phát sinh deadlock và chỉ 1 đơn được tạo (không phải 2 đơn cùng checkout commit vượt kho). C02 (hai checkout cùng 1 giỏ) phát sinh deadlock chứ không tạo 2 đơn hàng trùng.

7. **Bản chất phép đo BCrypt và so sánh Local vs Kaggle:**
   - *ChatGPT chỉ ra:* 62.28 ms trong B3 là HTTP P50 latency, không phải pure CPU execution time; và so sánh 689 RPS local với 99 RPS Kaggle là so sánh khập khiễng do khác biệt phần cứng (Host đa nhân vs 4 vCPU chia sẻ).

8. **Rủi ro của việc ép số lượng truy vấn N+1 về đúng 1 câu SQL:**
   - *ChatGPT chỉ ra:* Không được dùng `JOIN FETCH` collection kèm phân trang trong Spring Data JPA vì sẽ gây cảnh báo Hibernate `HHH000104` và kéo toàn bộ dữ liệu vào RAM để in-memory paging. Tiêu chí phải là giới hạn độ phức tạp câu lệnh không tăng tuyến tính theo N ($O(1)$ thay vì $O(N)$), thực tế là $\le 3$ câu SQL: 1 count + 1 page IDs + 1 batch items query.

---

## 3. NHỮNG ĐIỂM CHATGPT PHÂN TÍCH CHƯA ĐẦY ĐỦ HOẶC CẦN LÀM RÕ (CRITIQUE & GAPS)

Mặc dù bản dự thảo của ChatGPT có độ sâu lý thuyết cao, vẫn tồn tại một số điểm thiếu sót về chi tiết kỹ thuật thực tế:

1. **Hiểu lầm về Exception Hierarchy & Nguy cơ bắt nhầm ngoại lệ 500 sang 409:**
   - *ChatGPT nhận định:* `GlobalErrors` đã có handler `PessimisticLockingFailureException` nên không cần thêm handler cho `CannotAcquireLockException`.
   - *Thực tế kỹ thuật:* Trong Spring Data JPA:
     `CannotAcquireLockException extends PessimisticLockingFailureException extends ConcurrencyFailureException`.
     Do đó, đúng là `CannotAcquireLockException` đã được bao phủ nếu ngoại lệ ném ra trực tiếp từ tầng Repository. **TUY NHIÊN**, khi Hibernate thực hiện flush dirty tracking lúc transaction commit (sau khi thoát khỏi method service/repository), Spring sẽ bọc lỗi này vào **`TransactionSystemException`** (wrapping `RollbackException` wrapping `PersistenceException` wrapping `SQLException 1213` hoặc `1205`).
     Vì `GlobalErrors` **chưa bắt `TransactionSystemException`**, lỗi này bị trôi thẳng xuống fallback `@ExceptionHandler(Exception.class)` và biến thành **HTTP 500 INTERNAL_ERROR**! Đây chính là lý do kịch bản B6 ghi nhận lỗi 500 thay vì 409.
   - *CẢNH BÁO NGUY HIỂM:* **Không được bắt mọi `TransactionSystemException` rồi chuyển bừa thành 409!** Kỹ sư phải dùng `NestedExceptionUtils.getMostSpecificCause(e)` để kiểm tra root cause: chỉ khi là deadlock (MySQL 1213), timeout (MySQL 1205), hoặc `ConcurrencyFailureException` mới chuyển thành HTTP 409. Mọi nguyên nhân khác phải giữ nguyên HTTP 500 kèm full stack trace log.

2. **Bài toán First-Cart Race Condition chưa có giải pháp dứt điểm:**
   - *ChatGPT chỉ ra:* `GET /api/cart` không tạo cart, và cảnh báo race condition khi user chưa có cart mà gửi 2 request `POST /api/cart/items` đồng thời.
   - *Thiếu sót:* ChatGPT chỉ gắn cờ `OPEN` mà không đưa ra giải pháp cụ thể. Nếu dùng row lock `SELECT ... FOR UPDATE` trên bảng `carts`, một dòng chưa tồn tại thì không thể bị khóa!
   - *Giải pháp Antigravity đề xuất (`OD-03`):* Khóa neo (Lock Anchor) trên dòng người dùng đại diện trong bảng `users` (`SELECT id FROM users WHERE id = :userId FOR UPDATE`) trước khi kiểm tra/tạo `carts`. Đồng thời bỏ mọi tuyên bố "an toàn tuyệt đối", quy định rõ cơ chế bắt lỗi khi timeout hoặc deadlock.

3. **Cơ chế Admin PUT Stock và `@Version` Stale Reads:**
   - *ChatGPT chỉ ra:* `@Version` chỉ bảo vệ concurrent DB transactions, không chống được stale form đọc từ trước.
   - *Điểm cần làm rõ:* ChatGPT đề xuất thêm `expectedVersion` cho `PUT /api/foods/{id}`, nhưng nếu chỉ coi là "tùy chọn" thì **KHÔNG THỂ bảo vệ stale write đầy đủ**: một client cũ không gửi version vẫn ghi đè mù quáng.
   - *Giải pháp Antigravity đề xuất (`OD-02`):* Phân định 2 cấp độ: Full Protection (gửi version $\to$ chặn 409) và Transitional Legacy (không gửi version $\to$ chấp nhận ghi đè nhưng bắt buộc ghi log cảnh báo `WARN [AUDIT_UNPROTECTED_ADMIN_WRITE]`), kèm lộ trình chuyển đổi rõ ràng.

4. **Sự phối hợp giữa Atomic SQL Update và JPA Persistence Context (`OD-01`):**
   - *ChatGPT nhận định:* `entityManager.refresh()` không tự giải quyết mọi race condition và bulk SQL có thể làm stale JPA cache.
   - *CẢNH BÁO QUAN TRỌNG:* **Không mặc định `clearAutomatically = true` là an toàn trong mọi giao dịch!** `@Modifying(clearAutomatically = true)` xóa sạch 1st-level cache của EntityManager, khiến các entity đã tải trước đó (`User`, `Cart`, `Order`) bị detached. Nếu tiếp tục thao tác trên entity detached, Hibernate sẽ không đồng bộ dirty checking hoặc gây `LazyInitializationException`.
   - *Giải pháp tối ưu:* Thực thi câu lệnh Atomic SQL trừ kho ở đầu quy trình checkout, sử dụng projection query để lấy metadata (giá, tên món) mà không nạp đối tượng `Food` đầy đủ vào EntityManager. Đồng thời tăng `version = version + 1` ở mọi câu lệnh SQL trực tiếp.

---

## 4. CÁC LỖI TRONG ĐẶC TẢ ANTIGRAVITY TRƯỚC ĐÓ ĐÃ ĐƯỢC ĐIỀU CHỈNH

Qua quá trình rà soát đối chiếu, Antigravity đã nhận diện và hiệu đính các sai sót trong bản đặc tả cũ (`PHASE2_FINAL_REQUIREMENTS_AND_DESIGN_SPEC.md`):

| Mục | Đặc tả Antigravity cũ | Mã nguồn thực tế / Hiệu đính chuẩn | File & Line kiểm chứng |
| :--- | :--- | :--- | :--- |
| **Enum trạng thái** | `PENDING -> CONFIRMED -> PREPARING -> DELIVERING -> COMPLETED` | `PENDING, CONFIRMED, PROCESSING, SHIPPING, COMPLETED, CANCELLED` | `OrderStatus.java:3` |
| **Quyền hủy đơn** | "Chỉ cho phép từ PENDING sang CANCELLED" (áp dụng chung) | Customer chỉ hủy `PENDING`; Employee hủy được cả `PENDING`, `CONFIRMED`, `PROCESSING`. | `OrderService.java:101, 122-129` |
| **Hành vi `GET /api/cart`** | "Tự động tạo giỏ hàng rỗng nếu chưa tồn tại" | Trả về DTO rỗng trong RAM, không ghi vào CSDL. | `CartService.java:29-33` |
| **Bản chất C03** | Khẳng định C03 chứng minh "Double Stock Refund" | C03 chứng minh cả 2 request cùng nhận HTTP 200, nhưng tồn kho chỉ hoàn 3 (bị Lost Update chứ không phải hoàn 6). | `Phase1ConcurrencyProbe.java:368` |
| **Bản chất C04** | Coi `confirmed_by != null` trên đơn CANCELLED là lỗi dữ liệu | `confirmed_by` là vết kiểm toán lịch sử ghi nhận ai đã duyệt đơn trước khi bị hủy. | `OrderService.java:139-143` |
| **Mục tiêu N+1 Query** | "Giảm từ $1+N$ về đúng 1 câu lệnh duy nhất" | Giảm về $O(1)$ câu lệnh độc lập với $N$ (thực tế là $\le 3$ câu SQL: count + page IDs + batch items). | `OrderRepository.java:24-27` |
| **Tiêu chí nghiệm test** | "Bộ Concurrency Probe C01 đến C10 phải PASS 100%" | Probe cũ dùng để chứng minh lỗi; cần tạo bộ test mới `ConcurrencyCorrectnessTests` với assertions đúng cho Pha 2. | `Phase1ConcurrencyProbe.java` |
| **Xử lý ngoại lệ 409** | Tuyên bố `GlobalErrors` hoàn toàn chưa bắt `CannotAcquireLockException` | `CannotAcquireLockException` là con của `PessimisticLockingFailureException`. Lỗi 500 thực tế do `TransactionSystemException` bọc khi commit. | `GlobalErrors.java:66-70` |

---

## 5. DANH SÁCH YÊU CẦU PHA 2 ĐÃ ĐƯỢC CHUẨN HÓA

Toàn bộ yêu cầu kỹ thuật của Pha 2 được cấu trúc lại thành **12 Yêu cầu Chuẩn hóa** (chuẩn 22 mục thông tin):

- **`REQ-P0-01`**: Bảo toàn tồn kho & trừ kho nguyên tử dưới tải đồng thời (Stock Reservation & Conservation).
- **`REQ-P0-02`**: Điều phối đồng thời giỏ hàng & xử lý an toàn race condition tạo giỏ đầu tiên (Cart Concurrency & First-Cart Creation).
- **`REQ-P0-03`**: Tính nguyên tử trong chuyển trạng thái đơn hàng & hoàn kho đúng một lần (Order Lifecycle & Single Release).
- **`REQ-P0-04`**: Chuẩn hóa hợp đồng cập nhật thông tin món ăn & tồn kho của Admin (Admin Stock Mutation Contract).
- **`REQ-P0-05`**: Chuẩn hóa ma trận ánh xạ lỗi xung đột đồng thời HTTP 409 & phân loại ngoại lệ (Concurrency Exception Mapping).
- **`REQ-P0-06`**: Chuẩn hóa DDL Migration có phiên bản & ràng buộc toàn vẹn CSDL (Database Integrity & Versioned Migration).
- **`REQ-P0-07`**: Triệt tiêu phóng đại truy vấn N+1 trên danh sách đơn hàng `GET /api/orders` (Order Listing Query Optimization).
- **`REQ-P0-08`**: Xây dựng bộ kiểm thử tranh chấp đồng thời tích cực & bảo vệ 90 bài test cơ sở (Positive Concurrency Test Suite & Regression).
- **`REQ-P1-01`**: Đánh giá chỉ mục Composite & câu truy vấn tìm kiếm món ăn theo dữ liệu thực tế (Catalog Search & Index Evaluation).
- **`REQ-P1-02`**: Bảo vệ an toàn luồng xác thực BCrypt & nâng cao năng lực quan sát hệ thống (Auth Security & Observability).
- **`REQ-P2-01`**: Hỗ trợ Idempotency-Key tùy chọn cho API đặt hàng (Optional Client Checkout Idempotency - `OPEN_DECISION`).
- **`REQ-P2-02`**: Khảo sát & cân đối thông số kết nối Runtime Pool (Runtime Pool Sizing - Conditional).

---

## 6. DANH MỤC CÁC QUYẾT ĐỊNH KỸ THUẬT CÒN MỞ (`OPEN_DECISIONS`)

> [!IMPORTANT]
- **QUY TẮC PHÊ DUYỆT BẮT BUỘC:**
> Toàn bộ 6 quyết định dưới đây đang ở trạng thái **`PROPOSED`** (OD-01 đến OD-05) hoặc **`DEFERRED`** (OD-06).
> **Chỉ có Người dùng (Chủ dự án / Tech Lead) mới có thẩm quyền chuyển trạng thái sang `APPROVED`.**
> Báo cáo phản biện tuyệt đối không tự ý đánh dấu `APPROVED` cho bất kỳ quyết định nào.

| Mã OD | Tiêu Đề Quyết Định | Trạng Thái Đề Xuất | Giải Pháp Kỹ Thuật Khuyến Nghị | Cảnh Báo & Rủi Ro Kỹ Thuật |
| :---: | :--- | :---: | :--- | :--- |
| **`OD-01`** | Phối hợp Atomic Stock SQL, `@Version` & Persistence Context | **`PROPOSED`** | Atomic SQL update trực tiếp tại DB kết hợp tăng `version = version + 1`. Không lạm dụng `clearAutomatically=true` để tránh detached entity; thực thi trừ kho trước khi nạp entity hoặc dùng projection query. | Nếu dùng `clearAutomatically=true` sai vị trí, EntityManager sẽ detach các entity đã load (`User`, `Cart`), gây mất dirty flush hoặc `LazyInitializationException`. |
| **`OD-02`** | Version Precondition cho Admin PUT Stock (`PUT /api/foods/{id}`) | **`PROPOSED`** | Hỗ trợ trường `expectedVersion` trong body (hoặc header `If-Match`). Có 2 cấp độ: Full Protection (nếu gửi version $\to$ chặn 409 nếu stale) và Transitional Legacy (nếu không gửi version $\to$ chấp nhận ghi đè mù quáng kèm log cảnh báo `WARN [AUDIT_UNPROTECTED_ADMIN_WRITE]`). | Trường `expectedVersion` tùy chọn KHÔNG thể bảo vệ stale write đầy đủ đối với client cũ. Cần lộ trình deprecate sang bắt buộc ở pha sau. |
| **`OD-03`** | Lock Anchor trên `users` cho toàn bộ thao tác ghi giỏ & checkout | **`PROPOSED`** | Sử dụng dòng `users` (`userRepository.findByIdForUpdate(userId)`) làm điểm neo tuần tự hóa cho mọi thao tác ghi giỏ hàng và checkout. Giải quyết triệt để cuộc đua tạo giỏ đầu tiên (First-Cart Race). Thứ tự khóa: `users` $\to$ `foods (ASC)` $\to$ `orders`. | Loại bỏ tuyên bố "an toàn tuyệt đối". Các request dồn dập của cùng user có thể chạm `innodb_lock_wait_timeout` và phải được bắt chuyển đổi thành 409. |
| **`OD-04`** | State Machine chuyển trạng thái đơn hàng & hoàn kho một lần | **`PROPOSED`** | Phân quyền rõ ràng: Customer chỉ hủy `PENDING`; Employee hủy `PENDING`, `CONFIRMED`, `PROCESSING`. Chuyển trạng thái bằng Conditional Update tại DB; chỉ khi `affectedRows == 1` mới kích hoạt hoàn kho (theo thứ tự `food_id ASC`). Giữ nguyên `confirmed_by`/`confirmed_at` khi hủy đơn. | Nếu không kiểm tra `affectedRows`, nguy cơ hoàn kho 2 lần hoặc xung đột đồng thời giữa Customer và Employee. |
| **`OD-05`** | Quản lý Schema Migration có phiên bản qua Flyway | **`PROPOSED`** | Dùng Flyway Community Edition: `V1__init_baseline_schema.sql` (P1 snapshot), `V2__phase2_concurrency_and_constraints.sql` (P2 changes). Cấu hình `baseline-on-migrate: true`, `baseline-version: 1` cho CSDL cũ; chạy V1 $\to$ V2 cho DB mới/Testcontainers. Tách riêng `seed.sql`. | MySQL DDL có implicit commit; migration lỗi không tự rollback được, bắt buộc có script rollback thủ công `U2__*.sql` và dry-run. |
| **`OD-06`** | Hoãn lại Idempotency-Key & Giới hạn của retry bằng `EMPTY_CART` | **`DEFERRED`** | **HOÃN LẠI (DEFERRED sang các pha sau).** Minh bạch hóa giới hạn: HTTP 400 `EMPTY_CART` khi retry không phải là Idempotency hoàn chỉnh (không trả về `OrderDto`, không biết kết quả nếu không gọi `GET /api/orders`, và nếu bấm thêm món mới rồi retry sẽ tạo đơn trùng). | Giúp giữ phạm vi đồ án sinh viên tinh gọn, tập trung 100% vào các bài kiểm thử tranh chấp cốt lõi P0. |

---

## 7. ĐÁNH GIÁ MỨC ĐỘ SẴN SÀNG BÀN GIAO (DEVELOPER HANDOFF READINESS)

- **Trạng thái tài liệu:** `READY_FOR_APPROVAL` (Sẵn sàng trình duyệt).
- **Tính khả thi triển khai:** Cao. Không đòi hỏi bổ sung công nghệ phân tán bên ngoài (Redis, Kafka). Toàn bộ giải pháp nằm trọn vẹn trong khuôn khổ Layered Monolith (Spring Boot 3.5 + MySQL 8.4 InnoDB).
- **Tính nhất quán tài liệu:** Đã đối soát và đồng bộ 100% giữa Bản Đặc Tả Đầy Đủ (`PHASE2_FINAL_REQUIREMENTS_AND_DESIGN_SPEC.md`), Bản Handoff Cho Developer (`PHASE2_DEVELOPER_HANDOFF.md`) và Báo Cáo Phản Biện này (`PHASE2_SPEC_REVIEW_LOG.md`).
- **Rủi ro hồi quy:** Rất thấp nếu tuân thủ nghiêm ngặt quy tắc bảo vệ 90 baseline tests và kiểm tra tính tương thích API.
- **Khuyến nghị bước tiếp theo:** Người dùng (Chủ dự án) xem xét các quyết định mở tại Mục 6 và phê duyệt chuyển trạng thái sang `APPROVED_FOR_IMPLEMENTATION`. **Tuyệt đối KHÔNG bắt đầu viết code trước khi các quyết định mở được chốt.**
