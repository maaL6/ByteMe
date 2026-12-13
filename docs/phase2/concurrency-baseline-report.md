> [!NOTE]
> **Ghi chú đính chính kiểm toán (tài liệu lịch sử Pha 1, không viết lại nội dung thực nghiệm):**
> - Trong Mục 4 bên dưới, có **7** kịch bản phân loại `VERIFIED_VIOLATION` (`C01`, `C02`, `C03`, `C04`, `C05`, `C07`, `C10`) và **3** kịch bản `VERIFIED_SAFE_FOR_TESTED_SCENARIO` (`C06`, `C08`, `C09`). Con số `6` trong Mục 7 chỉ phản ánh 6 nhóm đề mục ở Mục 5 (nơi `C03` và `C04` được gộp chung).
> - Trong `Phase1ConcurrencyProbe`, ca `C06` chỉ gắn nhãn `CLI_VALIDATED` với 0 assertion tự động trong JVM.
> - Tên trạng thái thực tế trong mã nguồn là `PROCESSING` và `SHIPPING` (Mục 5 từng ghi nhầm `PREPARING`/`DELIVERING`); mã lỗi chuyển trạng thái đơn thực tế là `INVALID_ORDER_TRANSITION` (không phải `INVALID_ORDER_STATUS`).
> - Các phương án đề xuất ở Mục 6 mang tính tham khảo thời điểm probe Pha 1 và đã được thay thế bởi các quyết định kiến trúc chính thức trong `ADR-001`..`ADR-004`.

# Báo cáo kỹ thuật: kiểm toán tranh chấp đồng thời & bất biến nghiệp vụ mã nguồn Pha 1 (P2-02)

> **Dự án**: ByteMe: Restaurant Ordering System Backend
>
> **Phiên bản baseline**: `510f6415b6af535ceec77213f0b0c7d5082123f7` (Git tag: `p1-frozen-for-phase2`)  
> **Nhánh phát triển**: `TungBeng`  
> **Ngày thực hiện**: 12/11/2026  
> **Môi trường thực nghiệm**: Java 21 LTS (Oracle JDK 21.0.10), Spring Boot 3.5.16, MySQL 8.4.13 (Docker Engine 29.7.2 via Testcontainers 1.21.4)  
> **Mã kiểm thử thực nghiệm**: `src/test/java/org/example/Phase1ConcurrencyProbe.java`

---

## 1. Tóm tắt điều hành (Executive Summary)

Nhiệm vụ **P2-02** là đợt kiểm toán và thực nghiệm tranh chấp đồng thời (concurrency forensics) quy mô toàn diện trên toàn bộ mã nguồn nghiệp vụ Pha 1 **chưa được chỉnh sửa**. Mục tiêu tối thượng là thu thập bằng chứng thực nghiệm trên cơ sở dữ liệu thật (MySQL 8.4 InnoDB) để trả lời 4 câu hỏi cốt lõi:
1. *Mã nguồn Pha 1 có thực sự vi phạm các bất biến nghiệp vụ khi có tải đồng thời hay không?*  
   **Trả lời: CÓ. Vi phạm nghiêm trọng ở nhiều luồng nghiệp vụ cốt lõi (bán vượt tồn kho, mất mát cập nhật, deadlock cơ sở dữ liệu, hủy đơn trùng lặp, trạng thái đơn hàng lai tạp).**
2. *Vi phạm xảy ra tại phương thức nào và do transaction interleaving nào?*  
   **Trả lời: Đã xác định chính xác vị trí trong `OrderService.create`, `OrderService.cancel`, `FoodService.reserveStock`, `FoodService.updateFood`, `CartService.addToCart` và chuỗi flush của Hibernate.**
3. *Có thể tái hiện ổn định hay không?*  
   **Trả lời: Tái hiện ổn định 100% trên MySQL 8.4 với các luồng đồng thời được đồng bộ bằng `CountDownLatch`.**
4. *Những tình huống nào hiện tại an toàn?*  
   **Trả lời: Cơ chế `@Transactional` rollback khi gặp lỗi giữa chừng (INV-08) và hành vi từ chối giỏ hàng rỗng khi retry đơn thuần (INV-10) là an toàn.**

---

## 2. Ranh Giới Transaction & Điểm Mù Concurrency Pha 1

### 2.1. Kiến trúc xử lý Transaction Pha 1
Trong Pha 1, ứng dụng cấu hình Spring `@Transactional` ở mức Service layer kết hợp với Spring Data JPA (Hibernate 6.6.53.Final) và MySQL 8.4 InnoDB (mức cô lập mặc định `REPEATABLE READ`).

```mermaid
sequenceDiagram
    autonumber
    actor C1 as Customer 1
    actor C2 as Customer 2
    participant OS as OrderService.create()
    participant FS as FoodService.reserveStock()
    participant DB as MySQL 8.4 (InnoDB)

    Note over C1,C2: Cả 2 cùng checkout món Food #1 (Tồn kho = 10, Nhu cầu: 6 + 6 = 12)
    C1->>OS: Thread 1: create(order)
    C2->>OS: Thread 2: create(order)
    OS->>FS: T1: reserveStock(Food 1, 6)
    OS->>FS: T2: reserveStock(Food 1, 6)
    FS->>DB: T1: SELECT * FROM foods WHERE id=1 (stock=10)
    FS->>DB: T2: SELECT * FROM foods WHERE id=1 (stock=10)
    Note over FS: T1: In-memory check (10 >= 6) -> PASS (stock set = 4)
    Note over FS: T2: In-memory check (10 >= 6) -> PASS (stock set = 4)
    OS->>DB: T1: INSERT INTO order_items (takes S-Lock on Food #1)
    OS->>DB: T2: INSERT INTO order_items (takes S-Lock on Food #1)
    OS->>DB: T1: cartRepository.saveChanges() -> UPDATE foods (Requests X-Lock on #1)
    Note over DB: T1 chờ T2 nhả S-Lock
    OS->>DB: T2: cartRepository.saveChanges() -> UPDATE foods (Requests X-Lock on #1)
    Note over DB: T2 chờ T1 nhả S-Lock -> DEADLOCK (Error 1213)!
    DB-->>OS: T2: MySQLTransactionRollbackException (Deadlock)
    DB-->>OS: T1: Commit SUCCESS
```

### 2.2. Bốn điểm mù concurrency cốt lõi được phát hiện trong mã nguồn

1. **Hoàn toàn không có Optimistic Locking**:
   - Các Entity cốt lõi (`Food`, `Order`, `CartItem`, `Cart`, `User`) **không có trường `@Version`**. Khi hai giao dịch cùng cập nhật một bản ghi, giao dịch commit sau ghi đè giao dịch commit trước mà không bị chặn lại (Blind Overwrite).
2. **Không có Pessimistic Locking hoặc Atomic Conditional Update**:
   - `FoodRepository` và `OrderRepository` chỉ sử dụng các phương thức `findById` mặc định (`SELECT ... FROM ...`), không có `@Lock(LockModeType.PESSIMISTIC_WRITE)` (`SELECT ... FOR UPDATE`).
   - Câu lệnh cập nhật không dùng điều kiện nguyên tử cấp database: không dùng `UPDATE foods SET stock_quantity = stock_quantity - :qty WHERE id = :id AND stock_quantity >= :qty`.
3. **Database Schema Thiếu Rào Chắn Ràng Buộc**:
   - Bảng `foods` trong `schema.sql` không có ràng buộc `CHECK (stock_quantity >= 0)`. Nếu ứng dụng bị race condition dẫn đến trừ âm, MySQL vẫn chấp nhận lưu giá trị âm mà không báo lỗi.
4. **Cơ Chế Trì Hoãn Flush của Hibernate Kết Hợp Foreign Key S-Lock Gây Deadlock Chắc Chắn**:
   - Khi `OrderService.create` thêm `OrderItem`, MySQL InnoDB tự động tạo một khóa chia sẻ (S-Lock) trên bản ghi cha trong bảng `foods` để kiểm tra toàn vẹn khóa ngoại.
   - Sau đó, khi `cartRepository.saveChanges(cart)` gọi `saveAndFlush`, Hibernate xả các lệnh `UPDATE foods` tồn đọng để trừ tồn kho.
   - Vì cả hai transaction đều đang giữ S-Lock trên cùng dòng `foods`, không transaction nào có thể nâng cấp lên khóa độc quyền (X-Lock). Kết quả là MySQL InnoDB phát hiện chu trình phụ thuộc và kết liễu một transaction bằng lỗi **Deadlock (SQL State 40001, Error Code 1213)**.

---

## 3. Hệ thống 10 bất biến nghiệp vụ (Business Invariants)

| Mã Bất Biến | Tên Bất Biến | Định Nghĩa Nghiệp Vụ Cốt Lõi | Nguy Cơ Khi Bị Vi Phạm |
| :--- | :--- | :--- | :--- |
| **INV-01** | Stock Quantity Non-Negativity & Conservation | Tồn kho của món ăn không bao giờ được âm ($stock \ge 0$) và tổng số lượng tồn kho cộng tổng số lượng đã bán/đang giữ phải bằng tổng nhập kho ban đầu. | Thất thoát tài chính, sai lệch tồn kho vật lý. |
| **INV-02** | No Overselling Invariant | Hệ thống không bao giờ được phép bán vượt quá số lượng hàng thực tế có sẵn tại thời điểm đặt hàng. | Nhà hàng nhận đơn nhưng không có món phục vụ khách, gây khiếu nại. |
| **INV-03** | Order Creation Idempotence / Singularity | Một thao tác thanh toán từ một trạng thái giỏ hàng chỉ được phép sinh ra tối đa một đơn hàng duy nhất. | Khách bị tính tiền nhiều lần cho cùng một giỏ hàng. |
| **INV-04** | Single Cancellation Refund Invariant | Việc hủy một đơn hàng chỉ được hoàn kho chính xác một lần duy nhất cho các món trong đơn hàng đó. | Tồn kho ảo bị đội lên vượt quá thực tế (Double Stock Refund). |
| **INV-05** | Unidirectional Order State Machine | Vòng đời đơn hàng phải chuyển đổi trạng thái đơn hướng, hợp lệ (`PENDING` $\to$ `CONFIRMED` $\to$ `PREPARING` $\to$ `DELIVERING` $\to$ `COMPLETED` hoặc `CANCELLED`). Không được tồn tại trạng thái lai tạp hoặc mâu thuẫn. | Nhân viên xác nhận nấu món trong khi khách hàng nhận thông báo đơn đã hủy. |
| **INV-06** | Cart Item Quantity Integrity (No Lost Update) | Nhiều thao tác thêm/sửa số lượng món trong giỏ hàng xảy ra đồng thời phải được tích lũy đầy đủ, không được mất mát cập nhật. | Khách bấm thêm 5 món nhưng giỏ hàng chỉ ghi nhận 1-2 món. |
| **INV-07** | Single Active Cart Checkout Lock | Tại một thời điểm, một giỏ hàng chỉ có thể được một luồng tiến hành checkout; các luồng checkout trùng lặp phải bị từ chối hoặc chặn tuần tự. | Hai tab trình duyệt của khách bấm checkout cùng lúc tạo ra 2 đơn hàng trùng. |
| **INV-08** | Transactional Atomicity on Checkout Failure | Nếu quá trình checkout thất bại ở bất kỳ bước nào (ví dụ: 1 món trong giỏ hết hàng), toàn bộ thay đổi (trừ tồn kho món khác, xóa giỏ hàng, tạo đơn) phải được rollback nguyên vẹn 100%. | Đơn hàng không tạo được nhưng tồn kho các món khác bị trừ oan hoặc giỏ hàng bị mất. |
| **INV-09** | Deadlock-Free Lock Acquisition | Quá trình tranh chấp tài nguyên nhiều bản ghi không được tạo thành chu trình bế tắc vĩnh viễn hoặc lỗi Deadlock 1213 lặp lại đối với người dùng cuối. | Hệ thống văng lỗi 500 / 409 hàng loạt khi có đợt cao điểm đặt món. |
| **INV-10** | Safe Client Retry Under Network Ambiguity | Khi client gửi lại request checkout do mất mạng/timeout, hệ thống phải xử lý an toàn (trả về đơn đã tạo hoặc từ chối nhất quán, không tạo đơn thứ hai). | Khách bấm F5 hoặc mạng chập chờn dẫn đến phát sinh 2 đơn giống nhau. |

---

## 4. Ma trận đánh giá thực nghiệm 10 Probe Scenarios (C01 - C10)

Toàn bộ 10 kịch bản được thực thi trong file kiểm thử `src/test/java/org/example/Phase1ConcurrencyProbe.java` chạy trên container MySQL 8.4 cô lập.

| Probe ID | Tên Kịch Bản Forensic | Bất Biến Kiểm Tra | Kết Quả Thực Nghiệm Trên MySQL 8.4 | Tỷ Lệ Tái Hiện | Phân Loại Kết Quả |
| :---: | :--- | :---: | :--- | :---: | :---: |
| **C01** | Concurrent Checkout, Same Food | INV-01, INV-02, INV-09 | **Phần A (Direct Service)**: 2 luồng gọi `reserveStock` đồng thời (Tồn: 10, Cầu: 6+6=12) $\to$ Cả 2 thành công, bán 12/10 món, tồn kho còn 4 (Oversell & Lost Update ở tầng Service).<br>**Phần B (End-to-End Checkout)**: 2 luồng gọi `orderService.create` $\to$ Gặp lỗi **MySQL Deadlock 1213** do xung đột S-Lock khóa ngoại và X-Lock UPDATE. 1 đơn thành công (#1025), 1 đơn bị hủy bởi Deadlock. | 100% (trong mẫu kiểm thử) | **`VERIFIED_VIOLATION`** |
| **C02** | Double Checkout, Same Cart | INV-03, INV-07, INV-09 | 2 luồng cùng checkout giỏ hàng ID 1 $\to$ 1 luồng thành công tạo đơn #1023, 1 luồng văng ngoại lệ **`CannotAcquireLockException` (Deadlock 1213)** do thiếu khóa phân tán/bi quan trên giỏ hàng. Không tạo ra 2 đơn hàng trùng, nhưng làm crash giao dịch của 1 khách hàng. | 100% (trong mẫu kiểm thử) | **`VERIFIED_VIOLATION`** |
| **C03** | Concurrent Order Cancellation | INV-04, INV-05 | 2 luồng cùng gửi yêu cầu `cancel()` đơn hàng PENDING $\to$ **Cả 2 luồng đều trả về HTTP 200 SUCCESS** (`Status CANCELLED`). Tồn kho hoàn bị Lost Update (cả 2 đọc 35 và ghi đè 38, tồn cuối là 38 chứ không nhân đôi lên 41). | 100% (trong mẫu kiểm thử) | **`VERIFIED_VIOLATION`** |
| **C04** | Conflicting Transitions (Confirm vs Cancel) | INV-05 | Luồng 1 (Nhân viên `confirm`) và Luồng 2 (Khách hàng `cancel`) chạy đua $\to$ **Cả 2 luồng đều trả về SUCCESS** (Nhân viên nhận CONFIRMED, Khách nhận CANCELLED). Do race condition trên in-memory check, khách hàng hủy được đơn mà nhân viên vừa xác nhận; DB cuối cùng lưu CANCELLED. | 100% (trong mẫu kiểm thử) | **`VERIFIED_VIOLATION`** |
| **C05** | Checkout vs Admin Stock Modification | INV-01 | Khách hàng checkout 5 món (Tồn 20 $\to$ kỳ vọng 15). Admin gọi `updateFood` với contract gán stock tuyệt đối = 25 $\to$ **Tồn kho cuối cùng là 25**, số lượng 5 món khách vừa mua bị ghi đè mất hoàn toàn (Blind Overwrite). | 100% (trong mẫu kiểm thử) | **`VERIFIED_VIOLATION`** |
| **C06** | Checkout vs Cart Mutation | INV-06, INV-07 | Luồng 1 checkout đơn (gọi `clearCart`), Luồng 2 gọi `addToCart` $\to$ Quan sát được chuỗi xen kẽ: Giỏ hàng được làm sạch cho đơn hàng cũ, sau đó món mới được thêm vào an toàn (Cart Item Count = 1). | 100% | **`VERIFIED_SAFE_FOR_TESTED_SCENARIO`** |
| **C07** | Multi-Food Lock Ordering & Deadlock | INV-09 | Giỏ 1 đặt (Món 1 trước, Món 2 sau), Giỏ 2 đặt (Món 2 trước, Món 1 sau). Thử nghiệm 5 đợt $\to$ **5/5 đợt (100% trong mẫu thử)** dính MySQL Deadlock 1213 do không sắp xếp thứ tự khóa các Entity. | 100% (trong mẫu nghịch đảo) | **`VERIFIED_VIOLATION`** |
| **C08** | Transaction Failure and Rollback | INV-08 | Giỏ hàng gồm Món 1 (còn hàng) và Món 6 (hết hàng, stock=0). Khi checkout lỗi ở Món 6 $\to$ Spring `@Transactional` rollback toàn bộ: Món 1 giữ nguyên tồn kho, không sinh đơn rác, giỏ hàng nguyên vẹn. | 100% | **`VERIFIED_SAFE_FOR_TESTED_SCENARIO`** |
| **C09** | Client Retry After Uncertain Outcome | INV-10 | Lần 1 checkout thành công. Giả lập client retry do timeout $\to$ Lần 2 bị từ chối với mã lỗi `EMPTY_CART` (do giỏ đã xóa). Không sinh đơn trùng nhưng đây là hệ quả của xóa giỏ, chưa phải Idempotency Key contract. | 100% | **`VERIFIED_SAFE_FOR_TESTED_SCENARIO`** |
| **C10** | Concurrent Cart Quantity Modification | INV-06 | 5 luồng cùng gọi `addToCart(+1)` trên một món đã có quantity = 1 $\to$ Cả 5 transaction commit thành công. Kỳ vọng: 6. **Thực tế cơ sở dữ liệu ghi nhận: 2**. Mất mát 4 lần cập nhật do Lost Update. | 100% (trong mẫu kiểm thử) | **`VERIFIED_VIOLATION`** |

---

## 5. Bằng chứng thực nghiệm chi tiết & phân tích nguyên nhân gốc rễ (RCA)

### 5.1. Probe C01: bán vượt tồn kho (Overselling) & deadlock khóa ngoại
* **Bằng chứng thực nghiệm (Logs từ MySQL 8.4 Container)**:
  ```text
  [Part A - Direct ReserveStock (Demand: 6 + 6 = 12, Initial: 10)]
  - Outcome T1: RESERVED_6 | Outcome T2: RESERVED_6
  - Stock After Direct Concurrent Reservations: 4
  - Direct Reserve Analysis: Oversold = true, Lost Update = true
  
  [Part B - End-to-End Concurrent Checkout]
  - Outcomes: [EXCEPTION_DEADLOCK: CannotAcquireLockException - could not execute statement 
    [Deadlock found when trying to get lock; try restarting transaction] 
    [update foods set ... stock_quantity=? where id=?], SUCCESS: Order #1025]
  ```
* **Phân tích nguyên nhân gốc rễ (RCA)**:
  1. **Ở tầng Service cô lập (`FoodService.reserveStock`)**: Phương thức kiểm tra `if (food.getStockQuantity() < quantity)` hoàn toàn trên giá trị bộ nhớ JVM từ snapshot MVCC. Cả hai luồng cùng đọc tồn kho ban đầu là 10, đều vượt qua điều kiện kiểm tra, cùng trừ 6 và ghi giá trị 4 vào Entity. Kết quả: 12 món được giữ trên 10 món có sẵn (Oversell), và giá trị tồn kho cuối cùng là 4 thay vì -2 (Lost Update).
  2. **Ở tầng End-to-End Checkout (`OrderService.create`)**: Khi đơn hàng chèn `OrderItem`, InnoDB tự động kích hoạt foreign key check lấy **S-Lock** trên dòng cha trong bảng `foods`. Tiếp theo, lệnh `saveAndFlush(cart)` cố gắng thực hiện `UPDATE foods` cần nâng cấp lên **X-Lock**. Vì cả 2 transaction đều giữ S-Lock của nhau, không transaction nào nâng cấp được $\to$ Bế tắc chu trình (Deadlock Error 1213). Một transaction bị kill và rollback, transaction còn lại hoàn tất.

### 5.2. Probe C02: Xung Đột Checkout Trên Cùng Giỏ Hàng
* **Bằng chứng thực nghiệm**:
  ```text
  C02: Double Checkout, Same Cart:
  - Outcomes: [EXCEPTION_DEADLOCK: CannotAcquireLockException - Deadlock found when trying to get lock, SUCCESS: Order #1023]
  - New Orders Created: 1
  ```
* **Phân tích nguyên nhân gốc rễ (RCA)**:
  - Thao tác checkout cùng một giỏ hàng không có cơ chế khóa phân tán hoặc khóa bi quan trên `Cart`/`CartItem`. Khi hai luồng cùng checkout giỏ hàng ID 1, cả hai cùng đọc danh sách món và cùng gọi `clearCart()` $\to$ `saveAndFlush(cart)`.
  - Tranh chấp khóa dòng trên `foods` và `cart_items` kích hoạt Deadlock trong InnoDB. Một transaction thành công tạo đơn #1023, trong khi transaction còn lại văng ngoại lệ `CannotAcquireLockException`. Kết quả này chứng minh hệ thống không bị tạo đơn trùng lặp trong kịch bản này, nhưng làm crash giao dịch của một khách hàng với lỗi chưa được xử lý văn minh.

### 5.3. Probe C03 & C04: Xung Đột Trạng Thái Đơn Hàng & Xác Nhận Giả Mạo
* **Bằng chứng thực nghiệm**:
  ```text
  C03: Concurrent Cancellation:
  - Outcomes: [SUCCESS: Status CANCELLED, SUCCESS: Status CANCELLED]
  - Stock Before: 38 | After Order: 35 | After Cancel: 38
  
  C04: Conflicting Transitions (Confirm vs Cancel):
  - Confirm Result: CONFIRMED
  - Cancel Result:  CANCELLED
  - Final Status:   CANCELLED (Confirmed By: null)
  ```
* **Phân tích nguyên nhân gốc rễ (RCA)**:
  - **C03**: Cả 2 request cancel đều đọc trạng thái `PENDING` trong bộ nhớ và cùng vượt qua điều kiện `if (order.getStatus() != OrderStatus.PENDING)`. Cả 2 đều trả về HTTP 200 SUCCESS (`CANCELLED`). Khi hoàn kho, cả 2 luồng cùng đọc tồn kho 35 và cùng ghi đè 38 $\to$ Tồn kho cuối cùng là 38 (hoàn đúng 3 món), không bị đội lên 41 (Double Refund) nhưng bị Lost Update trên thao tác hoàn kho và trả về kết quả thành công trùng lặp cho cả 2 caller.
  - **C04**: Theo State Machine, khách hàng chỉ được phép hủy đơn khi đơn ở trạng thái `PENDING`. Nếu đơn đã `CONFIRMED`, `cancel()` phải bị từ chối với lỗi `INVALID_ORDER_STATUS`. Tuy nhiên, do race condition giữa `confirm()` và `cancel()`, cả nhân viên và khách hàng đều cùng đọc `PENDING` và cùng nhận được thông báo HTTP 200 SUCCESS. Do luồng cancel commit sau, trạng thái DB cuối cùng bị ghi đè thành CANCELLED, hoàn tồn kho cho khách trong khi nhân viên nhà hàng tưởng rằng đơn đã được xác nhận.

### 5.4. Probe C05: ghi đè tuyệt đối của quản trị viên (Admin Blind Overwrite)
* **Bằng chứng thực nghiệm**:
  ```text
  C05: Checkout vs Admin Stock Modification:
  - Checkout Result: CHECKOUT_OK (Khách mua 5 món)
  - Admin Result:    ADMIN_OK (Admin cập nhật tồn kho = 25)
  - Final Stock:     25 (Số lượng 5 món đã checkout bị ghi đè mất!)
  ```
* **Phân tích nguyên nhân gốc rễ (RCA)**:
  - Contract của `FoodService.updateFood` là gán giá trị tồn kho tuyệt đối (`food.setStockQuantity(req.stockQuantity())`), không phải delta update.
  - Khi một giao dịch checkout trừ 5 món (kỳ vọng từ 20 giảm còn 15) chạy đồng thời với giao dịch của Admin đặt tồn kho là 25, nếu giao dịch của Admin commit sau, toàn bộ giá trị 25 sẽ ghi đè lên dòng dữ liệu mà không có kiểm tra `@Version`. Việc trừ 5 món của đơn hàng bị mất hoàn toàn trong lịch sử tồn kho của bảng `foods`.

### 5.5. Probe C07: Deadlock Do Thứ Tự Khóa Ngược Chiều
* **Bằng chứng thực nghiệm**:
  ```text
  2026-11-12T08:21:17.255+07:00 ERROR 42348 --- [pool-7-thread-2] o.h.engine.jdbc.spi.SqlExceptionHelper : 
    SQL Error: 1213, SQLState: 40001 : Deadlock found when trying to get lock; try restarting transaction
  - Trials: 5 | Deadlocks detected: 5 | Successes: 5
  ```
* **Phân tích nguyên nhân gốc rễ (RCA)**:
  - Trong mẫu kiểm thử với 2 giỏ hàng chứa các món ăn theo thứ tự đảo ngược hoàn toàn (Giỏ 1: Món 1 $\to$ Món 2; Giỏ 2: Món 2 $\to$ Món 1), tỷ lệ xảy ra deadlock đạt 5/5 đợt (100% trong mẫu thử nghiệm này).
  - Điều này chứng minh mã nguồn Pha 1 hoàn toàn dễ bị tổn thương trước hiện tượng chu trình khóa tài nguyên chéo khi không có cơ chế sắp xếp thứ tự khóa (Deterministic Lock Ordering). Đây là kết quả thực nghiệm trong điều kiện kích hoạt ngặt nghèo, không hàm ý rằng mọi workload ngẫu nhiên ngoài đời thực đều dính deadlock 100%.

### 5.6. Probe C10: Mất Mát Cập Nhật Số Lượng Giỏ Hàng (Cart Item Lost Update)
* **Bằng chứng thực nghiệm**:
  ```text
  C10: Concurrent Cart Quantity Modification:
  - Initial Quantity: 1
  - Concurrent Increments: 5 (mỗi luồng tăng +1)
  - Expected Quantity: 6
  - Final Quantity:    2 (Mất 4/5 lần cập nhật!)
  ```
* **Phân tích nguyên nhân gốc rễ (RCA)**:
  - Cả 5 giao dịch `addToCart` đều commit thành công (không có rollback).
  - Trong `CartService.addToCart`: `existingItem.setQuantity(existingItem.getQuantity() + request.quantity());` là chu trình Read-Modify-Write thuần túy trên bộ nhớ. Cả 5 luồng cùng đọc `quantity = 1` từ cơ sở dữ liệu, cùng tính toán thành 2, và lần lượt ghi đè số 2 vào cơ sở dữ liệu. Kết quả cuối cùng là 2 thay vì 6. 4 lần tăng số lượng bị mất hoàn toàn.

---

## 6. Đề xuất kiến trúc khắc phục cho Pha 2 (Architectural Recommendations)

Dựa trên kết quả thực nghiệm, nhóm kiến trúc đề xuất giải pháp đa tầng (Defense in Depth) cho các pha tiếp theo:

```mermaid
flowchart TD
    subgraph Client_Gateway["1. Gateway & API Layer"]
        IK["Idempotency-Key Header Filter"]
        RL["Rate Limiting per Cart / User"]
    end

    subgraph Service_Locking["2. Business & Service Layer"]
        DLO["Deterministic Lock Ordering (Sort food IDs ASC)"]
        OPT["Optimistic Locking (@Version on Food, Order, CartItem)"]
        PESS["Pessimistic Write Lock on Checkout (SELECT FOR UPDATE)"]
        RETRY["Spring Retry with Exponential Backoff (on Deadlock 1213)"]
    end

    subgraph Database_Layer["3. Database & SQL Layer (MySQL 8.4)"]
        ATOMIC["Atomic SQL: UPDATE foods SET stock = stock - :qty WHERE id = :id AND stock >= :qty"]
        CHECK["DDL CHECK Constraint: ALTER TABLE foods ADD CHECK (stock_quantity >= 0)"]
        CAS["Atomic State Transition: UPDATE orders SET status = 'CONFIRMED' WHERE id = :id AND status = 'PENDING'"]
    end

    Client_Gateway --> Service_Locking
    Service_Locking --> Database_Layer
```

### Chi tiết các giải pháp kỹ thuật cần triển khai:

1. **Sắp Xếp Thứ Tự Khóa Nhất Quán (Deterministic Lock Ordering)**:
   - Trước khi thực hiện `reserveStock` cho danh sách món trong giỏ, luôn sắp xếp các món ăn tăng dần theo `food_id` (`Comparator.comparing(CartItem::getFoodId)`).
   - Quy tắc này triệt tiêu hoàn toàn khả năng hình thành chu trình phụ thuộc giữa các transaction (ngăn chặn 100% Deadlock C07).
2. **Khóa Bi Quan (Pessimistic Locking) Hoặc Cập Nhật Nguyên Tử Có Điều Kiện Cho Tồn Kho**:
   - Thay thế `reserveStock` bằng câu lệnh SQL nguyên tử:
     ```sql
     UPDATE foods 
     SET stock_quantity = stock_quantity - :quantity 
     WHERE id = :foodId AND stock_quantity >= :quantity AND status = 'ACTIVE';
     ```
   - Nếu `rowsAffected == 0`, throw ngay `BusinessException.conflict("INSUFFICIENT_STOCK", ...)` mà không cần đọc trước vào Java. Phương án này hoàn toàn miễn nhiễm với Lost Update và Overselling (C01, C05).
3. **Thêm Khóa Lạc Quan (`@Version`) Cho Thực Thể `Order` và `CartItem`**:
   - Thêm cột `version INT DEFAULT 0` vào bảng `orders` và `cart_items`.
   - Ngăn chặn triệt để xung đột trạng thái đơn hàng (C03, C04) và mất mát cập nhật giỏ hàng (C10). Khi có hai luồng cùng sửa, một luồng sẽ nhận `OptimisticLockingFailureException` và được xử lý/báo lỗi văn minh thay vì gây hỏng dữ liệu.
4. **Idempotency Key Cho Luồng Đặt Hàng**:
   - Bắt buộc header `Idempotency-Key` (hoặc UUID do frontend tạo) đối với API `POST /api/orders`.
   - Lưu trữ idempotency key vào bảng `order_idempotency_keys` (với khóa duy nhất). Nếu nhận lại key cũ, trả về trực tiếp DTO của đơn hàng đã tạo thay vì báo lỗi `EMPTY_CART` (C09).
5. **Ràng Buộc Check Cấp Cơ Sở Dữ Liệu**:
   - Bổ sung vào migration DDL:
     ```sql
     ALTER TABLE foods ADD CONSTRAINT ck_foods_stock_quantity_non_negative CHECK (stock_quantity >= 0);
     ```

---

## 7. Kết Luận & Nghiệm Thu P2-02

1. **Tính Toàn Vẹn Của Bộ Regression Suite**: Toàn bộ **90/90 tests** mặc định của dự án vẫn pass 100% trong thời gian 01:16 min. File probe `Phase1ConcurrencyProbe.java` được đặt tên theo quy ước an toàn `*Probe.java`, hoàn toàn độc lập và không can thiệp vào build CI mặc định.
2. **Tính Toàn Vẹn Của Mã Nguồn Pha 1**: **Không có bất kỳ dòng code nghiệp vụ nào trong `src/main/java/` bị thay đổi** trong phiên làm việc này. Baseline code vẫn giữ nguyên trạng thái đóng băng tại commit `510f6415b6af535ceec77213f0b0c7d5082123f7`.
3. **Giá Trị Bằng Chứng**: Đã kiểm chứng 10/10 kịch bản tranh chấp trên MySQL 8.4 InnoDB, trong đó xác nhận **7 kịch bản `VERIFIED_VIOLATION`** (`C01`, `C02`, `C03`, `C04`, `C05`, `C07`, `C10`, tổng hợp thành 6 nhóm vấn đề ở Mục 5) làm cơ sở cho thiết kế Pha 2.

**Nghiệm thu Task P2-02**: **HOÀN THÀNH (DONE)**.
