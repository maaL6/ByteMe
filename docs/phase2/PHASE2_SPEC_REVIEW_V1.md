# BYTEME: ĐẶC TẢ YÊU CẦU VÀ THIẾT KẾ PHA 2

**Bản dự thảo phối hợp để thẩm định giữa các tài liệu đặc tả, phiên bản 1.0 (12/11/2026)**
- **Phạm vi:** Phân tích Pha 1 → yêu cầu Pha 2 → kiến trúc mục tiêu → backlog → tiêu chí nghiệm thu. **Không phải mã triển khai.**
- **Repository:** [Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project)
- **Nhánh tài liệu:** `TungBeng`, commit tham chiếu `6816a7870ad6a713724a4df02a9cf85ff349019e`
- **Baseline sản phẩm Pha 1:** `510f6415b6af535ceec77213f0b0c7d5082123f7`
- **Trạng thái phê duyệt:** `DRAFT_FOR_REVIEW`, **chưa phê duyệt triển khai**.
**Nguyên tắc:** Mọi thay đổi có liên quan đến hợp đồng API, quy tắc nghiệp vụ và cơ sở dữ liệu phải được xác nhận trước khi viết code. Benchmark Kaggle chính thức diễn ra **sau** khi code Pha 2 hoàn chỉnh; nếu so sánh Pha 1/Pha 2, phải chạy trên cùng điều kiện.

> **Quy ước bằng chứng:** `SRC` = kiểm tra trực tiếp mã nguồn trong repository; `REP` = kết quả được Antigravity báo cáo từ thử nghiệm local nhưng tác giả bản đặc tả này chưa chạy lại; `INFER` = suy luận có cơ sở; `OPEN` = quyết định phải chốt; `PLAN` = yêu cầu/đề xuất cho Pha 2. Không được nâng cấp `REP` thành bằng chứng end-to-end hoặc biến `INFER` thành lỗi đã chứng minh.

## Mục lục

1. [Mục tiêu, phạm vi và nguyên tắc](#1-mục-tiêu-phạm-vi-và-nguyên-tắc)
2. [Nền tảng Pha 1: những gì phải giữ](#2-nền-tảng-pha-1-những-gì-phải-giữ)
3. [Ma trận tồn đọng và mức độ bằng chứng](#3-ma-trận-tồn-đọng-và-mức-độ-bằng-chứng)
4. [Bất biến nghiệp vụ và mô hình trạng thái](#4-bất-biến-nghiệp-vụ-và-mô-hình-trạng-thái)
5. [Kiến trúc mục tiêu và giao thức đồng thời](#5-kiến-trúc-mục-tiêu-và-giao-thức-đồng-thời)
6. [Đặc tả yêu cầu Pha 2 theo module](#6-đặc-tả-yêu-cầu-pha-2-theo-module)
7. [Hợp đồng API và quy tắc tương thích](#7-hợp-đồng-api-và-quy-tắc-tương-thích)
8. [Cơ sở dữ liệu, migration và tính khả hồi](#8-cơ-sở-dữ-liệu-migration-và-tính-khả-hồi)
9. [Yêu cầu phi chức năng và bảo mật](#9-yêu-cầu-phi-chức-năng-và-bảo-mật)
10. [Ma trận kiểm thử và nghiệm thu](#10-ma-trận-kiểm-thử-và-nghiệm-thu)
11. [Backlog triển khai cho lập trình viên](#11-backlog-triển-khai-cho-lập-trình-viên)
12. [Các quyết định còn mở](#12-các-quyết-định-còn-mở)
13. [Rủi ro và biện pháp kiểm soát](#13-rủi-ro-và-biện-pháp-kiểm-soát)
14. [Kế hoạch đánh giá sau khi triển khai](#14-kế-hoạch-đánh-giá-sau-khi-triển-khai)
15. [Ma trận truy vết và checklist phê duyệt](#15-ma-trận-truy-vết-và-checklist-phê-duyệt)
16. [Nguồn và giới hạn thẩm định](#16-nguồn-và-giới-hạn-thẩm-định)

---

## 1. Mục tiêu, phạm vi và nguyên tắc

### 1.1. Bài toán

ByteMe là backend phục vụ đăng ký/đăng nhập, quản lý món ăn, giỏ hàng và vòng đời đơn đặt món. Pha 1 cung cấp luồng nghiệp vụ hoàn chỉnh cho demo, nhưng các phép ghi cạnh tranh trên hàng tồn, cart và order có thể cho kết quả thiếu nhất quán; đường đọc danh sách có nguy cơ N+1. Pha 2 cần gia cố độ đúng nghiệp vụ và chất lượng vận hành **mà không phá bỏ nền tảng đã có**.

### 1.2. Mục tiêu bắt buộc

- `OBJ-01: Correctness`: Mọi đơn hàng đã commit phải có snapshot đúng; không nhận bán vượt số tồn khả dụng; mọi lần hoàn kho hợp lệ xảy ra đúng một lần; không có silent lost update trong thao tác cart có hợp đồng cộng dồn.
- `OBJ-02: Controlled contention`: Các xung đột, lock timeouts, deadlocks có kết quả xác định, transaction rollback, mã lỗi phù hợp; không bảo đảm zero deadlock trong mọi interleaving.
- `OBJ-03: Contract compatibility`: Giữ 18 API và RBAC cốt lõi, snapshot tiền tệ `BigDecimal`, mô hình DINE_IN/DELIVERY, phân trang và OpenAPI; thay đổi request/response cần quyết định riêng.
- `OBJ-04: Quality`: Kiểm thử ở tầng service, HTTP và MySQL InnoDB; bảo vệ regression gốc 90 tests được báo cáo PASS, đồng thời bổ sung tests để phát hiện lỗi concurrency thực sự.
- `OBJ-05: Evidence-based optimization`: Tối ưu ORM/index/config chỉ khi có quan sát SQL/query plan, data scale và bằng chứng; không áp RPS cứng từ môi trường local cho Kaggle.
- `OBJ-06: Handoff`: Người khác có thể thực hiện theo thứ tự, biết chính xác file chịu tác động, quyết định, phụ thuộc, lỗi chấp nhận được và cách chứng minh hoàn thành.

### 1.3. Không nằm trong phạm vi cốt lõi

Microservices, Kafka/RabbitMQ, Redis, full CQRS/Event Sourcing, frontend, payment gateway thực, thay database, đổi ngôn ngữ, giảm BCrypt cost để làm đẹp benchmark. Caffeine, read model, idempotency-record table, search engine và pool riêng **chỉ là ứng viên tùy điều kiện**.

### 1.4. Các cổng quyết định (stage gates)

| Gate | Điều kiện qua | Ai phê duyệt | Điều chưa được làm |
|---|---|---|---|
| G0: Chốt tài liệu | Các `OPEN` trong §12 được giải đáp, phân loại bằng chứng đúng, phạm vi/backlog chốt | Chủ dự án + người code | Chưa đổi mã nghiệp vụ |
| G1: Thiết kế | Giao thức đồng thời xuyên suốt inventory/admin/cart/order được review; API/migration plan nhất quán | Người code + reviewer | Chưa chạy sửa đại trà |
| G2: Code hoàn chỉnh | Tests theo requirement + toàn bộ regression PASS; migration chạy trên DB test | QA + người code | Chưa công bố performance gains |
| G3: Benchmark cuối | Pha 1/Pha 2 chạy cùng môi trường Kaggle, dataset/workload/config được khóa; có kết quả đo | Người phụ trách benchmark | Không so local và Kaggle như cùng một phép thử |

---

## 2. Nền tảng Pha 1: những gì phải giữ

### 2.1. Kiến trúc đã triển khai (`SRC`)

- **Runtime:** Java 21, Spring Boot 3.5.x, Spring MVC/Tomcat, Spring Security, Spring Data JPA/Hibernate, MySQL 8.4/InnoDB. Phiên bản chi tiết đo đạc thuộc manifest hiện có, không được tự hiểu là runtime cố định cho mọi máy.
- **Layered monolith:** HTTP Controller → Service (@Transactional) → Repository → MySQL. Có ports/adapters trong auth; không gọi toàn bộ hệ thống là hexagonal.
- **JWT RS256, BCrypt, RBAC:** CUSTOMER / EMPLOYEE / ADMIN; tiếp tục phân quyền theo chủ sở hữu tài nguyên. Không tự đổi chính sách mật khẩu hay JWT vì mục tiêu tăng RPS.
- **7 bảng:** `users`, `categories`, `foods`, `carts`, `cart_items`, `orders`, `order_items`; có PK/FK/UNIQUE, và `orders` không lưu tổng tiền như một cột độc lập.
- **Snapshot đơn hàng:** `order_items.food_name`, `unit_price`, `quantity` lưu lịch sử; tiền tổng cộng tính từ snapshot `BigDecimal`.
- **Giỏ là nguồn dữ liệu cho checkout:** Giá/số lượng order không lấy từ request checkout tùy ý; service đọc nội dung cart.
- **`spring.jpa.open-in-view: false` và transaction đọc** đã có; không được báo là cải tiến mới.
- **Kiểm thử:** Báo cáo Antigravity ghi full Surefire `90/90 PASS` với MySQL Testcontainers; đây là baseline regression để bảo vệ khi code, **không chứng minh tự động an toàn concurrency**.

### 2.2. Danh mục 18 API (`SRC`, kiểm tra trong code/hand-off)

| UC | HTTP | Quyền Pha 1 | Mục đích | Quy tắc cần giữ |
|---|---|---|---|---|
| 01 | `POST /api/auth/register` | Public | Đăng ký | Validation/unique email-phone |
| 02 | `POST /api/auth/token` | Public | Login/JWT | RS256, BCrypt, rate limit hiện hữu |
| 03 | `GET /api/foods` | Public | Menu, category | ACTIVE-only, thứ tự hiện hành |
| 04 | `GET /api/foods/{id}` | Public | Chi tiết | 404 khi không có/không active theo hợp đồng hiện có |
| 05 | `GET /api/foods/search` | Public | Tìm kiếm | Literal keyword, category, giới hạn độ dài |
| 06 | `POST /api/foods` | ADMIN | Tạo món | Name uniqueness/category hợp lệ |
| 07 | `PUT /api/foods/{id}` | ADMIN | Sửa món, giá, tồn kho | Contract tồn kho tuyệt đối cần chốt trước cải tiến |
| 08 | `DELETE /api/foods/{id}` | ADMIN | Ngừng bán | Soft-delete, không xóa lịch sử |
| 09 | `GET /api/cart` | CUSTOMER | Xem giỏ | **Không tạo giỏ trong DB nếu chưa tồn tại** |
| 10 | `POST /api/cart/items` | CUSTOMER | Thêm quantity | Cộng dồn khi item đã tồn tại |
| 11 | `PUT /api/cart/items/{cartItemId}` | CUSTOMER | Đặt quantity | Set giá trị tuyệt đối; khác phép `POST` cộng dồn |
| 12 | `DELETE /api/cart/items/{cartItemId}` | CUSTOMER | Xóa item | Không được thao tác cart người khác |
| 13 | `POST /api/orders` | CUSTOMER | Checkout | Cart snapshot, tồn kho, order snapshot, clear cart trong một transaction |
| 14 | `GET /api/orders/{orderId}` | CUSTOMER/EMPLOYEE | Xem đơn | Customer chỉ xem đơn của mình |
| 15 | `DELETE /api/orders/{orderId}` | CUSTOMER | Khách hủy | **Chỉ PENDING** |
| 16 | `POST /api/orders/{orderId}/confirm` | EMPLOYEE | Xác nhận | PENDING → CONFIRMED |
| 17 | `PUT /api/orders/{orderId}/status` | EMPLOYEE | Tiến triển/hủy | State machine theo loại order |
| 18 | `GET /api/orders` | CUSTOMER/EMPLOYEE | Danh sách phân trang | Customer của mình, employee hàng đợi; giữ filter/page/sort |

**Điểm sửa so với tài liệu cũ:** `CartService.getCart()` trả về DTO giỏ rỗng nếu không có, **không** tạo row mới. Giá trị enum trạng thái hiện hành là `PENDING`, `CONFIRMED`, `PROCESSING`, `SHIPPING`, `COMPLETED`, `CANCELLED`, không phải `PREPARING`/`DELIVERING`.

### 2.3. Mô hình nghiệp vụ đang hoạt động

- `DINE_IN`: cần `tableNumber`, loại trừ thông tin giao hàng/COD; tiến tới `COMPLETED` từ `PROCESSING`.
- `DELIVERY`: cần recipient/phone/address, loại trừ `tableNumber` và CASH; tiến tới `SHIPPING`, rồi `COMPLETED`.
- Customer cancel chỉ khi `PENDING`. Employee `updateStatus` cho phép `CANCELLED` từ `PENDING`, `CONFIRMED`, `PROCESSING`, nhưng không từ `SHIPPING`.
- Với một order đã CONFIRMED rồi CANCELLED, `confirmedAt/confirmedBy` có thể vẫn tồn tại như **dấu vết lịch sử**, không mặc nhiên là trạng thái lai tạp.

### 2.4. Sơ đồ hiện trạng

```mermaid
flowchart LR
    User[HTTP client] --> Security[JWT / Role checks]
    Security --> C[Controllers]
    C --> S[Business services]
    S --> R[Spring Data repositories]
    R --> DB[(MySQL 8.4)]
    S -. transaction .-> DB
```

---

## 3. Ma trận tồn đọng và mức độ bằng chứng

**Quy tắc phân loại:** `CONFIRMED_SOURCE_GAP` (thiếu cơ chế thấy được từ code), `REPORTED_REPRODUCTION` (log/probe được Antigravity báo cáo), `NEEDS_CORRELATION` (kết luận vẫn thiếu trace/contract), `OPTIONAL_PERFORMANCE`, `OPEN_REQUIREMENT` (chưa có thỏa thuận về tính năng).

| ID | Hiện trạng / tác động | Bằng chứng đúng mức | Mức ưu tiên nghiên cứu | Pha 2 xử lý |
|---|---|---|---|---|
| F-01 | Check-then-act trừ tồn kho `FoodService.reserveStock` có nguy cơ lost update/oversell | `SRC`; C01 direct service `REP`: 2×6 được nhận khi stock 10 | P0 | Đảm bảo check và trừ cùng operation có kiểm soát; tích hợp checkout |
| F-02 | Checkout cạnh tranh sinh deadlock/error | C01 end-to-end, C02, C07 và B6 `REP`; chưa có deadlock graph trong bản đọc | P0 | Quy tắc lock/order và policy retry/error, không cam kết zero deadlocks |
| F-03 | Cart cộng quantity trên entity đã load, mất cập nhật | `SRC`; C10 `REP` quantity 1 + 5 increment, final 2 | P0 | Serialize per cart / atomic updates, kiểm tra tất cả thao tác |
| F-04 | Order status/hủy đọc rồi ghi thiếu compare-and-set | `SRC`; C03/C04 `REP`; double refund thực sự chưa được chứng minh chỉ bằng stock cuối | P0 | Chốt nguồn quyết định một lần, release once, preserving actor/transition |
| F-05 | Admin PUT stock absolute có thể ghi đè transaction kho | `SRC`; C05 `REP`; semantics của absolute override `OPEN` | P0 | Cùng concurrency protocol, precondition cho stale UI hoặc stock adjustment mới |
| F-06 | Hai checkout cùng cart chưa có điểm đồng bộ thống nhất | `SRC`; C02 `REP`: một thành công, một deadlock **không phải đã tạo hai order** | P0 | Single consumable cart generation, cạnh tranh có phản hồi xác định |
| F-07 | `GlobalErrors` đã catch PessimisticLockingFailureException 409, nhưng chưa bao phủ mọi kiểu conflict | `SRC` | P0 | Chuẩn hóa mapping theo exception, không đổi tất cả thành 500/409 máy móc |
| F-08 | `orders.findPage` + map DTO đọc `order.items` LAZY theo N | `SRC`; số 16 `Questions`/request trong báo cáo chưa chứng minh attribution | P1 | Đo SQL chuẩn và chọn fetching plan không tăng tuyến tính theo N |
| F-09 | Search `lower(name/description) LIKE '%...%'` ít phù hợp B-tree | `SRC`; hiệu ứng dataset lớn chưa đo | P1/điều kiện | EXPLAIN + dataset scale; chỉ chọn index/fulltext khi giữ semantics |
| F-10 | `foods.stock_quantity` chưa có `CHECK >= 0` | `SRC` schema | P0/P1 | Constraint và migration, không thay thế kiểm soát giao dịch |
| F-11 | Cart quantity/OrderItem quantity, giá chưa được ràng buộc đầy đủ bởi DB | `SRC` schema | P1 | Rà soát `quantity > 0`, `price >= 0` tương thích dữ liệu/DTO |
| F-12 | Checkout retry mất response chưa trả lại kết quả cũ theo key | `SRC`; C09 retry sau clear cart trả EMPTY_CART | P2/OPEN | Idempotency key chỉ khi được phê duyệt; không gọi clear cart là idempotency |
| F-13 | Login BCrypt nặng khi tỷ lệ auth cao | `SRC` thuật toán, B3 local `REP`; 62.28 ms là HTTP P50, không phải CPU sample | P1/điều kiện | Giữ bảo mật, profiling trước tuning/rate policy |
| F-14 | Tomcat threads và Hikari pool có cấu hình khác nhau | Config `SRC`, nguy cơ pool wait `INFER` | P2/điều kiện | Quan sát pending/acquire time trước khi đổi |
| F-15 | Benchmark B4/B6 gộp expected business rejections với failures | K6 summary `REP` | P1 tài liệu/test | Metric theo endpoint/status và successful orders/s |
| F-16 | Migration từ schema `CREATE IF NOT EXISTS` không tự cập nhật existing tables | `SRC` comment schema | P0 điều kiện triển khai | Versioned migration/upgrade/rollback procedure |
| F-17 | Cập nhật OpenAPI và mapping errors nếu thiết kế thay đổi | `SRC` static OpenAPI | P0 | Contract tests, cập nhật docs sau quyết định |
| F-18 | Tính tái lập benchmark local ≠ Kaggle CPU | P2-03 local `REP`, Kaggle mới `NOT_RUN` | P1 cuối dự án | Kaggle sau code, rerun cả P1/P2 trên cùng điều kiện |
| F-19 | Password/keys trong công cụ benchmark phải cô lập | Báo cáo đã tạo local `tools/keys/` | P0 governance | Không commit secrets; test credentials/disposable only |

### 3.1. Chỉnh lại kết luận C01 đến C10, tránh dùng sai bằng chứng

| Probe | Có thể kết luận từ báo cáo hiện có | Không được tự suy ra |
|---|---|---|
| C01 | Direct `reserveStock` mất cập nhật/accepted quantity vượt stock; end-to-end checkout gặp deadlock | Hai checkout end-to-end đều commit vượt kho |
| C02 | Hai checkout một cart: một thành công, một deadlock | Đã tạo hai order cùng lúc |
| C03 | Hai cancel return success trong probe; stock cuối cho thấy lost update | Đã hoàn stock **hai lần** nếu không có phép đo khác |
| C04 | Confirm và Cancel return success | Trạng thái cuối CANCELLED là bất hợp lệ theo state machine (nhân viên được phép hủy CONFIRMED) |
| C05 | Admin absolute update cuối 25 | Mọi update absolute 25 đều là mất cập nhật nếu chưa chốt semantics/precondition |
| C06 | Một interleaving mutation sau clear cart không phát hiện lỗi | Mọi checkout-vs-mutation đều an toàn |
| C07 | Deadlock 5/5 trials được báo cáo | Xác suất deadlock production = 100%; thứ tự khóa giải quyết tuyệt đối |
| C08 | Transaction rollback trong tình huống hết hàng được báo cáo | Mọi lỗi giữa transaction đã được bao phủ |
| C09 | Retry sau commit nhận EMPTY_CART, không duplicate trong thử nghiệm đó | Hệ thống đã có idempotency semantics |
| C10 | 5 lần tăng qty commit thành công (nếu log thực sự xác nhận), final 2 thay vì 6 | Tỷ lệ lỗi B4 2.75% tương đương tỷ lệ lost update |

### 3.2. Hiệu năng: cách sử dụng kết quả P2-03

B0 đến B7 là **kết quả đo local được báo cáo**, dùng tạo giả thuyết và test plan. Chưa dùng RPS, HTTP P50 của auth, global `Questions`, hoặc bảng mixed workload để áp chỉ tiêu Kaggle hay khẳng định nguyên nhân tuyệt đối. Không trộn request throughput với successful checkout throughput. Không coi 0% HTTP errors là dữ liệu nghiệp vụ đúng 100%.

---

## 4. Bất biến nghiệp vụ và mô hình trạng thái

### 4.1. Bất biến bắt buộc

| ID | Phát biểu có thể kiểm tra | Điểm kiểm tra |
|---|---|---|
| INV-01 | `foods.stock_quantity >= 0` sau mọi committed transaction | DB query + CHECK |
| INV-02 | Tổng số lượng order đã **commit chấp nhận** sau một khoảng thời gian không vượt supply hợp lệ cho khoảng đó, trừ khi có nhập/điều chỉnh kho được ghi nhận | Dataset cố định, order_items, stock ledger/test reconciliation |
| INV-03 | Khi checkout thất bại, không tồn tại order/items dở dang, stock/cart không bị thay đổi ngoài transaction | DB before/after |
| INV-04 | Mỗi lần chuyển `order.status → CANCELLED` hợp lệ chỉ có một transaction nhận quyền release stock; mọi retry không release lần hai | Transition + committed stock delta |
| INV-05 | Trạng thái theo `canMove()` và loại order; không thể hồi sinh `COMPLETED/CANCELLED` | Transition matrix |
| INV-06 | `POST addToCart(+q)` đã commit phải cộng đúng q nếu không nhận conflict; `PUT update` phải set đúng quantity theo precondition đã công bố | Cart row + event outcomes |
| INV-07 | Hai thao tác cart/checkout đồng thời cùng account không tạo snapshot nội tại tự mâu thuẫn hoặc mất dữ liệu đã được acknowledge | Cart generation, order_items |
| INV-08 | Chỉ owner/customer được thao tác giỏ/đơn thuộc mình; employee/admin đúng RBAC | Security + HTTP |
| INV-09 | Snapshot order item (`food_name`, `unit_price`, `quantity`) không đổi khi giá/tên sau đó được chỉnh | DB/DTO |
| INV-10 | Khi deadlock/lock-timeout/version conflict xảy ra, giao dịch rollback; response theo contract; không có partial success | Exception + DB |
| INV-11 | Thời gian và actor fields phản ánh những transition đã thành công, không xóa lịch sử xác nhận khi hủy hợp lệ sau xác nhận | Order rows |
| INV-12 | Tập item của order đúng snapshot nhất quán của cart được chọn tại điểm checkout có hiệu lực | Snapshot comparison |

### 4.2. State machine hiện tại (source of truth)

| Trạng thái trước | Chuyển trạng thái hợp lệ | Điều kiện |
|---|---|---|
| `PENDING` | `CONFIRMED`, `CANCELLED` | Customer cancel chỉ tại đây; employee có thể confirm/cancel |
| `CONFIRMED` | `PROCESSING`, `CANCELLED` | Employee |
| `PROCESSING` | `CANCELLED`, `COMPLETED` với DINE_IN, `SHIPPING` với DELIVERY | Employee |
| `SHIPPING` | `COMPLETED` | Employee |
| `COMPLETED` | Không | Terminal |
| `CANCELLED` | Không | Terminal |

**Không yêu cầu** mỗi lần Confirm và Cancel đồng thời phải có đúng một HTTP success nếu hai transaction có thể tuần tự hợp lệ `PENDING→CONFIRMED→CANCELLED`; điều bắt buộc là **lịch sử, thứ tự và quyền truy cập nhất quán với serialization đã chốt**. Cần ghi rõ liệu UI/employee chấp nhận một chuyển trạng thái được follow bởi một chuyển khác trong thời gian rất ngắn, hay bắt buộc precondition theo version.

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> CONFIRMED
    PENDING --> CANCELLED
    CONFIRMED --> PROCESSING
    CONFIRMED --> CANCELLED
    PROCESSING --> COMPLETED: DINE_IN
    PROCESSING --> SHIPPING: DELIVERY
    PROCESSING --> CANCELLED
    SHIPPING --> COMPLETED
    COMPLETED --> [*]
    CANCELLED --> [*]
```

### 4.3. Phân biệt action semantics

- **Add**: cộng q vào item (`POST /cart/items`), không phải set q.
- **Update**: thay quantity tuyệt đối (`PUT /cart/items/{id}`), có thể cần version/precondition để chống stale UI.
- **Admin stock update**: hiện tại gán quantity tuyệt đối qua PUT Food; không mặc định tương đương delta nhập kho.
- **Cancel**: chuyển trạng thái có điều kiện kèm quyền stock restoration đúng một lần.
- **Retry**: HTTP retry không mặc nhiên là hành động mua mới; nếu chưa có idempotency key, phải công bố giới hạn.

---
## 5. Kiến trúc mục tiêu và giao thức đồng thời

### 5.1. Giữ layered monolith, không đổi technology stack theo phong trào

```mermaid
flowchart TB
    HTTP[HTTP / existing API + optional approved preconditions] --> SEC[Security filter + RBAC]
    SEC --> CTL[Controllers + ApiError mapper]
    CTL --> OS[Order service / transaction boundary]
    CTL --> CS[Cart service / transaction boundary]
    CTL --> FS[Food service / transaction boundary]
    OS --> COORD[Shared concurrency protocol]
    CS --> COORD
    FS --> COORD
    COORD --> REPO[Repositories / conditional writes / locks]
    REPO --> DB[(MySQL InnoDB)]
    OBS[Metrics + trace/test diagnostics] -.-> CTL
    OBS -.-> COORD
```

Không xây `Shared concurrency protocol` thành một tầng runtime hoặc service mới nếu hiện trạng chỉ cần quy ước thiết kế. Tên trong sơ đồ chỉ biểu thị **các quy tắc thống nhất** giữa repository/service, không phải yêu cầu tạo package/framework mới.

### 5.2. Giao thức cần chốt trước khi code (Design Contract DC-01..DC-09)

| ID | Quy tắc thiết kế | Lý do |
|---|---|---|
| DC-01 | Mỗi checkout là **một transaction** xử lý cart snapshot, stock, order/items và clear cart | Tránh partial commit |
| DC-02 | Tất cả đường sửa cùng một `foods` row (checkout, cancel, admin, soft-delete nếu liên quan) tuân thủ **cùng giao thức lock/version** | Tránh atomic SQL bỏ qua optimistic version |
| DC-03 | Chuyển status của Order phải được kiểm tra **ngay tại điểm ghi được bảo vệ**, không chỉ đọc trước trong JVM | Chống race/hủy lặp |
| DC-04 | Mọi mutation cart và checkout cùng user phải có cùng điểm tuần tự hóa, cả trường hợp cart chưa tạo | Ngăn double checkout/lost update |
| DC-05 | Lock ordering phải nhất quán cho những transaction khóa nhiều `Food`, `Cart`, `Order`; rà soát cả INSERT FK, không chỉ sắp `food_id` | Giảm khả năng deadlock, không hứa zero |
| DC-06 | Deadlock/lock-timeout/optimistic conflict rollback; retry chỉ khi thao tác an toàn, có giới hạn và transaction mới | Ngăn duplicate/partial side effects |
| DC-07 | SQL bulk update phải quản lý rõ `version`, `updated_at`, persistence context và snapshots. `refresh()` chỉ là một phần của bài toán | Không để JPA state cũ ghi đè SQL |
| DC-08 | `cancelled_at`, `confirmed_at`, `confirmed_by` và `completed_at` phản ánh lịch sử transition hợp lệ; không reset thông tin vì tiện code | Đúng lịch sử đơn hàng |
| DC-09 | Không giữ lock khi gọi các tác vụ chậm/ngoại vi; không có remote calls trong transaction nếu chưa duyệt | Giảm contention |

### 5.3. Các phương án consistency cần so sánh

**Kho hàng: ba lựa chọn**

- **A. Atomic conditional SQL**: `affectedRows = 1` mới coi như đã đặt trước stock; phải cập nhật `version` nếu dùng optimistic locking cho Admin; đảm bảo snapshot giá/status nhất quán qua cùng transaction, tránh managed `Food` stale. Ưu: ngắn, tránh check-then-act. Nhược: bulk SQL/JPA context, điều phối nhiều rows, FK/flush order.
- **B. Pessimistic row lock**: lấy `FOR UPDATE` các `Food` theo thứ tự cố định rồi check/modify trong transaction. Ưu: dễ bảo đảm snapshot name/price/stock cùng lúc. Nhược: lock giữ lâu, deadlock vẫn có thể có; cần đọc query plan và các đường ghi khác.
- **C. Optimistic CAS/version check**: UPDATE với `WHERE version = expected` và tăng version, retry có điều kiện. Ưu: kiểm soát stale data. Nhược: dễ conflict ở hotspot; phải áp xuyên suốt các writer, retry sau transaction mới.

**Khuyến nghị có điều kiện:** thiết kế **một cơ chế nhất quán cho Food**; có thể dùng atomic decrement/increment cùng `version = version+1`, và các đường sửa Admin mang precondition/version. Trước khi khóa phương án, dựng proof-of-concept test-only trên MySQL và xác nhận case mix stock/cancel/admin/soft-delete; đây là yêu cầu cho lúc triển khai, chưa code ở bản tài liệu này.

**Cart: hai lựa chọn**

- **A. Serialize theo parent cart / user** (recommended candidate): tạo/định danh cart an toàn, khóa parent trong mọi thao tác cart và checkout, xử lý insert row unique. Ưu: bảo vệ cả thay đổi tập items; nhược: mức tranh chấp per user, chú ý null cart.
- **B. Atomic item quantity + CAS/unique**: phù hợp POST tăng số lượng; **không tự giải quyết** xung đột giữa checkout, clearCart, PUT set và DELETE. Có thể kết hợp A.

**Order transition: hai lựa chọn**

- **A. Pessimistic `Order` lock + in-transaction state check**: dễ thực thi chính sách transition, giữ nguyên lịch sử; nhược contention và lock ordering.
- **B. Conditional SQL status/version update**: `affectedRows = 1` như bằng chứng giao dịch được phép release. Phải bảo đảm `Order` managed entity không flush đè, và `confirmed*`/`cancelled*` cập nhật chính xác; không giới hạn `WHERE status = PENDING` cho tất cả employee cancellations.

### 5.4. Các interleaving cần đáp ứng

1. **Tồn kho 10, khách A/B cùng đặt 6:** tối đa một checkout được nhận nếu không có replenishment; order snapshot và stock khớp transaction thành công. Deadlock có thể xảy ra nhưng không trả partial success.
2. **Cùng cart checkout x2:** chỉ một lần consume snapshot của cùng thế hệ giỏ; lần kia nhận conflict/business rejection xác định hoặc kết quả idempotent nếu tính năng được duyệt.
3. **Add + clear checkout:** mutation thành công không được biến mất im lặng; serialization quyết định nó thuộc order đang tạo hay cart cho lần kế tiếp.
4. **Cancel x2:** chỉ một giao dịch được quyền hoàn kho; giao dịch còn lại nhận trạng thái hiện thời hoặc conflict theo contract.
5. **Employee confirm vs customer cancel:** nếu cancel xảy ra trước confirm, confirm không thể áp dụng; nếu confirm xảy ra trước customer cancel, customer cancel không hợp lệ. **Employee cancel sau confirm** vẫn có thể hợp lệ.
6. **Admin stock PUT vs checkout:** phải thống nhất ý nghĩa stock absolute và version/rebase. Không được nhận cả hai thao tác nhưng mất thay đổi mà không báo conflict trong chính sách bảo vệ đã chọn.
7. **Order with 2 foods, concurrent inverse order:** không để deadlock chưa xử lý đi thành trạng thái nửa vời; trace và retry policy xác định.
8. **Admin soft-delete vs checkout:** nếu status đổi INACTIVE trước reservation được chấp nhận thì checkout phải từ chối; nếu reservation commit trước soft-delete thì order đã đặt không bị xóa lịch sử.

---

## 6. Đặc tả yêu cầu Pha 2 theo module

Mỗi yêu cầu dưới đây là **đặc tả hành vi cần đạt**, không bắt buộc áp nguyên xi phương án hiện thực. Các phương án gắn `OPEN` phải được G0/G1 phê duyệt trước implementation.

### FR-01: Đặt trước tồn kho đúng khi có đồng thời (MUST, P0)

- **Hiện trạng:** `FoodService.reserveStock` tải Food, kiểm tra `stockQuantity < quantity`, sửa biến trong entity; `OrderService.create` duyệt `Map` cart, gọi reserve, tạo OrderItem rồi lưu order và clear cart. Không có compare-and-set hay row lock rõ ràng trong source.
- **Đầu vào:** Cart snapshot từ DB, mỗi item có `foodId`, `quantity > 0`, món ACTIVE; `CreateOrderRequest` qua validation hiện có.
**Hành vi yêu cầu:**

- Check availability và decrement phải là một bước được DB bảo vệ; không dựa vào giá trị entity đọc trước có thể stale.
- Mỗi item của order đã commit phải tương ứng với một lượng stock trừ đúng một lần; mỗi order thất bại rollback mọi item, order row và clear cart.
- Không được chấp nhận món INACTIVE; status, giá, tên cho snapshot phải tuân theo một điểm nhất quán được mô tả rõ. Giá không lấy từ input do client khai.
- Không có stock âm, overflow/underflow; trường hợp thiếu hàng sử dụng error code tương thích `INSUFFICIENT_STOCK` với 409 nếu phù hợp API hiện hành.
- Ghi với nhiều `foodId` theo thứ tự nhất quán hoặc có phương án xử lý deadlock; không khẳng định việc sắp `foodId` loại bỏ hết deadlock.
- Tất cả writer của `Food` phải tham gia DC-02/DC-07.

**Edge cases:** trùng `foodId` trong cart, status đổi khi đang checkout, admin tăng/giảm stock, multi-food một món hết, lock timeout, connection drop trước/sau commit, retry, JPA persistence context cũ, 0 affected rows.

**Thiết kế đề xuất:** atomic conditional update có điều kiện `stock >= qty`, `status ACTIVE`, tăng version đồng bộ nếu dùng version strategy; với snapshots/flush order cần thử trên MySQL thật. Cân nhắc `FOR UPDATE` nếu snapshot giá/status và lock ordering dễ chứng minh hơn. **Không chốt SQL cuối trước khi review toàn bộ writer paths.**

**Acceptance:** AC-STOCK-01..05: (1) 2×6/stock10, accepted quantity ≤10; (2) 50 requests tranh 10 units, committed quantity ≤10; (3) multi-item failure rollback cả giỏ/order/stock; (4) admin vs checkout không silent overwrite; (5) cancelled order restore đúng qty một lần. Ghi đầy đủ DB final state, success/conflict, không chỉ HTTP 2xx.

### FR-02: Điều phối đồng thời giỏ hàng và checkout (MUST, P0)

- **Hiện trạng:** `CartService.addToCart` `findByUserId` hoặc create cart; tìm existing item trong collection, cộng quantity trong JVM, `saveAndFlush`; PUT set và DELETE remove; checkout lấy `LinkedHashMap` snapshot rồi `clearCart`.
**Hành vi yêu cầu:**

- Per customer, mọi cart mutation và checkout có điểm serialization rõ ràng.
- Khi cart chưa tồn tại, hai request cùng tạo không được sinh duplicate row hoặc generic HTTP 500; xử lý unique constraint hợp lệ và return code xác định.
- `POST +q` đã commit phải cộng đủ q; `PUT =q` phải tôn trọng precondition về stale reads nếu đã được duyệt, tránh tự coi PUT tương đương increment.
- REMOVE và CLEAR có thứ tự với ADD; không để request được acknowledge thành công rồi mất dữ liệu do checkout race ngoài contract.
- Checkout consume một cart snapshot một lần; sau một checkout thành công, giỏ có thể nhận items cho lần đặt sau theo trình tự hợp lệ.
- Hỗ trợ cart của user hiện có hoặc chưa tạo; không thay đổi GET Cart chỉ vì cần tạo lock row.

**Thiết kế đề xuất:** khóa parent cart hoặc user row trước khi đọc/chỉnh items, thống nhất thứ tự lock với food/order; atomic item upsert chỉ là tối ưu phụ. Nếu chuyển sang version-based, phải chỉ rõ xử lý orphanRemoval/collection mutation, unique insert và retry.

**Edge cases:** same item concurrent add, empty cart, two first-cart creations, mixed PUT/POST, `delete` vs checkout, value overflow, food INACTIVE, constraint violation, missing item, own vs other user.

**Acceptance:** AC-CART-01: qty1+5 increments đã commit ⇒ qty6, hoặc đúng số increments accepted nếu conflict; AC-CART-02: two simultaneous checkout same generation ⇒ ≤1 order; AC-CART-03: add vs checkout không silent loss; AC-CART-04: first-create race không 500; AC-CART-05: role/ownership giữ nguyên.

### FR-03: Vòng đời đơn hàng và hoàn kho một lần (MUST, P0)

- **Hiện trạng:** `cancel` customer chỉ PENDING; `updateStatus` employee dựa `canMove`, cho phép CANCELLED từ PENDING/CONFIRMED/PROCESSING. `moveTo` hoàn kho khi next=CANCELLED, rồi set status tại commit.
**Hành vi yêu cầu:**

- Validation chuyển trạng thái và quyền phát sinh stock release phải gắn với cùng một điểm kiểm soát transaction.
- Chỉ lần chuyển hợp lệ **chưa CANCELLED → CANCELLED** mới tăng stock. Hai request đồng thời không được cùng được quyền release.
- Customer chỉ cancel PENDING; employee cancel cả CONFIRMED/PROCESSING như state machine hiện hành, không cancel SHIPPING/COMPLETED.
- Nếu một transaction đang confirm và một transaction khác cancel, kết quả tương đương một thứ tự có thể giải thích được. `PENDING→CONFIRMED→CANCELLED` có thể hợp lệ đối với **employee**; customer không được cancel sau CONFIRMED.
- `confirmedAt`, `confirmedBy` có thể vẫn tồn tại nếu order sau đó CANCELLED; phải giữ lịch sử đúng và không tự xóa các trường trên.
- Transaction thất bại phải rollback cả status/timestamps và stock restoration.

**Thiết kế:** sử dụng order row lock hoặc conditional transition với affected-row gate; nếu dùng SQL bulk cần quản lý flush/version. Cần chốt policy khi cùng lúc employee confirm/employee cancel và customer cancel.

**Acceptance:** AC-ORDER-01: hai cancel cùng order ⇒ đúng một release; AC-ORDER-02: transition matrix tất cả trạng thái/loại order; AC-ORDER-03: timestamp/actor; AC-ORDER-04: cancellation failure rollback; AC-ORDER-05: Customer/Employee role boundaries; AC-ORDER-06: safe duplicate responses.

### FR-04: Quy tắc Admin sửa kho và thông tin món (MUST, P0; contract OPEN)

**Hiện trạng:** `FoodService.updateFood` set giá/tên/category/status và **stockQuantity tuyệt đối** khi có field, không có precondition version từ client. Việc thêm `@Version` vào Food chỉ giúp conflict nếu hai transaction trùng thời gian xử lý ở DB, **không phát hiện chắc chắn stale form được mở từ lâu rồi mới submit**.

**Mục tiêu:** Admin không vô tình che mất giao dịch tồn kho đã commit; nếu Admin muốn kiểm kê điều chỉnh tuyệt đối, hành vi phải minh bạch, có precondition hoặc audit logic.

**Lựa chọn hợp đồng:**

- **A (ưu tiên giữ API, requires approval):** PUT vẫn set absolute, nhưng khi sửa stock phải gửi precondition `If-Match`/expectedVersion từ snapshot Admin đã xem. Nếu stale → 409 hoặc 412 theo hợp đồng duyệt. Cần thêm cách client lấy version mà không phá backward compatibility; nếu optional, legacy requests không được gọi là fully protected.
- **B:** Tách `POST /api/foods/{id}/stock-adjustments` cho nhập/xuất delta có ghi lý do, còn PUT metadata không chạm stock trừ khi có quyền/condition riêng.
- **C (minimal):** Serialize trên row lock và chấp nhận absolute set có thể ghi đè qty đã checkout theo chính sách **điều chỉnh kiểm kê sau bán**, có logging và audit. Không gắn nhãn lost update nếu đó là yêu cầu đã chốt; nhưng phải công bố rõ.

**Acceptance:** AC-ADMIN-01: test checkout/admin interleavings; AC-ADMIN-02: stale version bị phát hiện nếu chọn A; AC-ADMIN-03: price/name snapshot order không đổi sau Admin update; AC-ADMIN-04: status inactive tương tác checkout đúng.

### FR-05: Phản hồi lỗi và retry có kiểm soát (MUST, P0)

**Hiện trạng:** `GlobalErrors` đã có `BusinessException` 400/403/404/409; `DataIntegrityViolationException` 409; `PessimisticLockingFailureException` 409 `CONCURRENT_UPDATE`; `Exception` fallback 500. Do đó **không phải hệ thống hoàn toàn thiếu HTTP 409**.

**Yêu cầu:**

- Chỉ thêm mapping cần thiết cho optimistic failure, lock timeout, `CannotAcquireLockException` hoặc DB exceptions thực sự có thể xuất hiện qua Spring translation, **kiểm tra inheritance để không tạo handler chồng chéo**.
- Trả mã business rõ: `INSUFFICIENT_STOCK`, `INVALID_ORDER_TRANSITION`, `CART_CONFLICT` hoặc `CONCURRENT_UPDATE`/`CONCURRENCY_CONFLICT` theo chính sách đã chốt; giữ ApiError shape/status/path và không log dữ liệu nhạy cảm.
- Không mặc định tất cả deadlocks đều retry được vô điều kiện: chỉ retry transaction mới, giới hạn số lần, jitter/backoff nếu cần và phải xét thao tác an toàn/idempotent. Thất bại sau retry → response có tính dự báo; hệ thống không được commit nửa vời.
- Không biến lỗi lập trình, validation hoặc DB migration thành 409 để che giấu.
- Không đổi mã HTTP cũ của `EMPTY_CART`/invalid transition khi chưa có API approval.

**Acceptance:** AC-ERROR-01: unit/web tests từng exception family; AC-ERROR-02: không lộ stacktrace/secrets; AC-ERROR-03: idempotent/retry-safe tests; AC-ERROR-04: deadline và retry exhaustion; AC-ERROR-05: no partial DB state.

### FR-06: Database constraints và migration có phiên bản (MUST, P0/P1)

- **Hiện trạng:** schema `CREATE TABLE IF NOT EXISTS`, chưa có automated upgrade existing schema. Các bảng Food/Cart/Order có một số lỗ hổng CHECK.
**Yêu cầu:**

- Một quy trình migration có phiên bản, được lựa chọn rõ (Flyway/Liquibase/manual SQL managed) và chỉ một nguồn thẩm quyền.
- Kiểm tra existing data trước khi thêm CHECK và version columns, backup trên môi trường non-disposable, chạy test upgrade from P1 dataset; không chạy reset destructive trên DB dùng chung.
- `foods.stock_quantity >= 0`, `cart_items.quantity > 0`, `order_items.quantity > 0`, `foods.price >= 0`/`>0` sau khi rà soát domain rule; không thêm CHECK không phù hợp seed/legacy dữ liệu.
- Nếu dùng version columns: type/default, Hibernate @Version mapping, cách bulk SQL increment, cả checkout/cancel/admin đều thống nhất.
- Indexes chỉ thêm sau query plan review; tránh duplicate index với FK/UNIQUE hiện có.
- MySQL DDL implicit commit: migration có preflight/backup/recovery, không giả định rollback DDL cả batch như transaction DML.
- Schema và seed gốc vẫn cho phép tạo DB mới từ đầu; tránh drift giữa `src/main/resources/db` và `kaggle/dataset`.

**Acceptance:** AC-DB-01: deploy upgrade P1→P2 thành công giữ dữ liệu/PK/FK; AC-DB-02: fresh install P2; AC-DB-03: invalid constraints fail đúng; AC-DB-04: version consistency tests; AC-DB-05: rollback/recovery instructions; AC-DB-06: schema checksum/manifest updated.

### FR-07: Đọc danh sách đơn không N+1 (SHOULD, P1)

**Hiện trạng:** `OrderService.list` gọi `findPage` và map `OrderDto::fromEntity`, trong đó duyệt `order.getItems()`. Lazy load có nguy cơ 1 query/order; count nằm riêng. `OrderRepository` phân trang theo `createdAt DESC, id DESC`, role CUSTOMER giới hạn `userId`, employee queue theo trạng thái mặc định.

**Yêu cầu:**

- Kết quả JSON, `total`, page/size, filter status/type, thứ tự chính xác như P1; owner isolation và role checks không được thay đổi.
- Độ phức tạp SQL cho collection loading nên không tăng tuyến tính theo N trong cùng page; tiêu chí query-count đo qua Hibernate statistics/trace hoặc request-correlated SQL, không dựa duy nhất vào global MySQL `Questions`.
- Cách đề xuất: page order IDs/headers, batch fetch items theo IDs, khôi phục order trong original sort; count có thể là query thứ ba. Các phương án khác: `@BatchSize`, batch fetching, DTO projection.
- Không dùng `JOIN FETCH` collection với pagination trong cùng query theo cách gây in-memory pagination hoặc row duplication.
- Chứng minh đúng đối với 0,1,5,20,100 orders nếu test dataset cho phép; kiểm thử trường hợp same timestamp, filter, customer/employee, nonempty items, large result.

**Acceptance:** AC-READ-01: output identical; AC-READ-02: page semantics/rbac identical; AC-READ-03: SQL statement growth bounded by chosen strategy, không N+1; AC-READ-04: P95/allocations không bị suy giảm ngoài ngưỡng đã duyệt trong identical test env.

### FR-08: Tìm kiếm/catalog và index theo dữ liệu (SHOULD, P1 có điều kiện)

- **Hiện trạng:** `lower(name) LIKE '%keyword%' OR lower(description) LIKE ...`, có escape `!` cho `%`/`_`, lọc ACTIVE/category. Seed chỉ có 18 foods.
**Yêu cầu:** giữ đúng semantics tìm kiếm tiếng Việt, ký tự đặc biệt, escape, category, thứ tự và status. Đánh giá D0 (seed) và dataset scale dùng cho khảo sát; `EXPLAIN ANALYZE` trước/sau; không tự tuyên bố composite index giải quyết substring search khi wildcard dẫn đầu. Nếu FULLTEXT thay thế, cần chốt behavior Unicode, tokenizer, stopwords, partial-word matching; chỉ thay khi được duyệt contract.

**Acceptance:** AC-SEARCH-01: corpus equivalence; AC-SEARCH-02: explain/index evidence; AC-SEARCH-03: benchmark controlled; AC-SEARCH-04: no query regression trên D0 và D-large.

### FR-09: Bảo mật, Auth và quan sát hoạt động (SHOULD, P1)

**Yêu cầu:** tiếp tục RBAC/JWT/BCrypt; giữ rate-limiter trong mức an toàn, không disable bằng benchmark script mà coi đó là cấu hình production; không để key, tokens, password, private host paths xuất hiện Git, logs và notebooks. Ghi structured logs cho conflict/deadlock gồm request correlation ID, safe orderId/foodId (nếu chính sách cho phép), exception type và retry count; không ghi payload cá nhân hoặc token. Expose health/metrics ở phạm vi được bảo vệ. Bộ đo tối thiểu: error distribution theo endpoint, DB connection wait, transaction conflict, query count, GC/JFR chỉ ở diagnostic run.

**Acceptance:** AC-SEC-01: auth/ownership tests; AC-SEC-02: secret scan; AC-OBS-01: mỗi conflict có event không lộ secret; AC-OBS-02: metrics không làm lộ data; AC-OBS-03: có cách phân biệt business rejection và system failure.

### FR-10: Test/CI/reproducibility (MUST, P0)

- **Hiện trạng:** Suite regression 90 tests được báo PASS; `Phase1ConcurrencyProbe.java` là forensic tool tách khỏi Maven default, kết quả có thể log violation mà test vẫn thành công.
**Yêu cầu:**

- Giữ 90 baseline cases, không đổi assertion để ép PASS; chạy `mvn test` đúng config, không chỉ `-Dtest=*Test` (có class `*Tests`).
- Giữ probe nguyên bản như bằng chứng Pha 1; **thiết kế test regression MỚI có assertions đúng hành vi Pha 2**, không chỉ yêu cầu old forensics probe “PASS”.
- MySQL Testcontainers thực, parallel transactions có independent connections; latches/barriers/timeout/cleanup; evidence DB state, outcomes, repeat trials.
- Tách dữ liệu seed và disposable test; schema migration tests fresh + upgrade; exception mapping tests, auth/role tests.
- Pipeline CI phù hợp quyền Docker của runner; nếu CI unavailable ghi manual reproducibility plan, không giả giả CI PASS.

**Acceptance:** AC-QA-01: 90 legacy PASS; AC-QA-02: P2 concurrency assertions pass; AC-QA-03: migration tests; AC-QA-04: repeatability; AC-QA-05: regression failures không bị suppress; AC-QA-06: test artifacts có versions/config.

### FR-11: Tính năng idempotency ở checkout (COULD, P2; OPEN)

**Không bắt buộc để chốt P2 core.** Nếu duyệt: định nghĩa scope `(customerId, idempotencyKey)`; request payload hash; TTL; lưu outcome **trong cùng transaction** với order; concurrent same key trả cùng kết quả hoặc trạng thái pending rõ ràng; same key/different payload trả conflict; bảo vệ không leak đơn của user khác; retry sau mất response trả `201` + cùng `orderId` nếu committed. Cần thỏa thuận khi key expired, network failed before commit và repeated request sau cart refill. Nếu không làm: OpenAPI ghi rõ hiện trạng retry có thể nhận `EMPTY_CART`, không được gọi là idempotency bảo đảm.

### FR-12: Tối ưu runtime / cache / mở rộng (COULD, P2)

Chỉ đưa vào backlog thực thi khi post-implementation profiling hoặc yêu cầu vận hành chứng minh. Không cài Caffeine/Redis/thread pool/auth split mặc định; không lấy Tomcat 200/Hikari 50 làm lỗi thực tế nếu chưa có pool wait metrics. Kế hoạch khảo sát phải định nghĩa workload và budget, giữ BCrypt cost và security protections.

---
## 7. Hợp đồng API và quy tắc tương thích

### 7.1. Nguyên tắc mặc định

- Giữ URL/method, RBAC và JSON field bắt buộc của 18 UC. Các field mới chỉ được bổ sung khi backward compatibility rõ ràng; thay đổi semantics stock PUT/checkout retry là **contract decision** dù endpoint không đổi.
- Trả `ApiError` theo shape hiện hành `{status, code, message, path, fields?}`; không sáng tạo payload error không tương thích trừ khi có API versioning.
- `GET /api/orders` phải giữ `page`, `size`, `status`, `orderType`, sort `createdAt DESC, id DESC`, `total` và owner visibility.
- Không để trace/debug/internal error rò rỉ vào HTTP; kiểm tra security response của `401`/`403` dưới Spring Security riêng với controller exception handlers.

### 7.2. Ma trận response kỳ vọng cần duyệt

| Endpoint/operation | Thành công | Business rejection | Concurrency/system behavior | Ghi chú |
|---|---|---|---|---|
| `POST /api/orders` | `201 Created`, `Location`, `OrderDto` | `EMPTY_CART` theo P1; stock thiếu `409 INSUFFICIENT_STOCK` | rollback; `409` cho conflict nhận dạng được hoặc `503` khi tạm không phục vụ theo contract; không generic 500 do lock conflict đã dự đoán | Không tự retry vô hạn |
| `POST /api/cart/items` | `200` theo P1 response | inactive/unavailable, validation | conflict nếu không thể serialize; request được ACK phải được áp dụng | Cộng quantity |
| `PUT /api/cart/items/{id}` | `200` | missing item/invalid qty | stale precondition nếu chọn version contract | Set quantity |
| `DELETE /api/orders/{id}` CUSTOMER | `200 OrderDto` | role/ownership; status≠PENDING → `409 INVALID_ORDER_TRANSITION` | double cancel không release twice | Preserve client contract |
| `POST /api/orders/{id}/confirm` EMPLOYEE | `200 OrderDto` | invalid transition → `409` | serialized transition | Only PENDING→CONFIRMED |
| `PUT /api/orders/{id}/status` EMPLOYEE | `200 OrderDto` | invalid transition → `409` | one transition effect per commit | Employee cancel from CONFIRMED/PROCESSING still supported |
| `PUT /api/foods/{id}` ADMIN | `200 FoodDto` | invalid/category/name conflict | stale stock version → precondition/conflict theo OPEN-02 | `stockQuantity` absolute P1 |

*Các mã HTTP thành công phải được xác nhận lại với controller/OpenAPI tương ứng khi Antigravity review; trong bảng trên, một số response shape ghi theo mẫu có sẵn và không phải tuyên bố mọi status đã được audit độc lập.*

### 7.3. API changes có điều kiện

- **Nếu dùng precondition:** bổ sung response version/ETag hoặc endpoint metadata, và `If-Match`/expectedVersion khi Admin sửa stock; làm rõ behavior của client P1 không gửi precondition.
- **Nếu thêm stock-adjustment endpoint:** xác định permission ADMIN, payload delta, lý do, idempotency nếu cần, validation overflow, transaction behavior, audit trail.
- **Nếu thêm idempotency key:** thêm header tùy chọn P2 với scope/TTL/result replay, tránh trả cùng kết quả cho key khác user hoặc payload khác.
- **Khi đổi error codes:** mapping từ `CONCURRENT_UPDATE`/`CONCURRENCY_CONFLICT` và existing BusinessException phải được ghi migration table + OpenAPI tests.

---

## 8. Cơ sở dữ liệu, migration và tính khả hồi

### 8.1. Mô hình hiện tại và sửa đổi dự kiến

| Bảng | Đang có (`SRC`) | Thay đổi ứng viên | Điều kiện |
|---|---|---|---|
| `users` | Email/phone unique, role/status CHECK, hash validation | Không bắt buộc đổi | Giữ auth/RBAC |
| `categories` | Unique name | Index review nếu có filter mới | Chỉ khi EXPLAIN |
| `foods` | `stock_quantity INT NOT NULL`, `status`, `price`, FK category | CHECK stock ≥0; có thể CHECK price; version nếu protocol chọn | Preflight existing rows; all writers join version |
| `carts` | 1 cart/user UNIQUE, FK user | Có thể `version`/lock anchor; không tạo row ở GET | First-cart race design |
| `cart_items` | `cart_id,food_id` unique; quantity INT | CHECK qty>0; item version nếu chọn | Không thay thế parent lock nếu cần serialize clearCart |
| `orders` | Status, type, `confirmed_by/at`, `cancelled_at`, `completed_at`; FK | `version` hoặc conditional status; audit fields chỉ khi cần | Preserve employee transitions |
| `order_items` | Immutable food_name/unit_price/quantity snapshot | CHECK quantity>0; price rule nếu domain duyệt | Lịch sử bất biến |
| `idempotency_records` | Chưa tồn tại | **Chỉ thêm nếu FR-11 được duyệt** | TTL/payload hash/owner/security |

### 8.2. Migration rollout sequence (thiết kế, không phải lệnh thực thi)

1. Tạo inventory of existing schema, row counts, invalid values, FK/index names, JPA validation hiện tại. Ghi backup/restore procedure cho database không disposable.
2. Chốt protocol trước: cột version thêm ở bảng nào, default, cách bulk SQL tăng version, compatibility với DTO/API.
3. Thiết kế migration được đánh số, có precondition, chạy chính xác một lần, phân biệt fresh install và upgrade từ Pha 1.
4. Thử trên bản sao dữ liệu P1 trong disposable MySQL 8.4. Test case fail giữa migration, document recovery do DDL implicit commits.
5. Thử schema check: ràng buộc từ chối stock âm/quantity 0, unique/FK giữ nguyên; bản ghi P1 không bị mất.
6. Thử application startup với schema sau migration; `spring.jpa.*` không âm thầm auto-upgrade schema trái source-of-truth.
7. Cập nhật schema tạo mới, notebook Kaggle / seed mirrors có kiểm soát; checksum và version manifest.
8. Chỉ deploy trong một bước được kiểm soát sau code review, có plan khôi phục riêng.

### 8.3. Cơ chế reset test/benchmark

- **Logical DML reset:** khôi phục dữ liệu seed/relationships theo transaction nếu tool fail-fast và rollback được xác minh; **không** đảm bảo AUTO_INCREMENT trở về mức ban đầu.
- **Disposable DB recreation:** dùng cho thí nghiệm cần fresh schema/counters. DDL không thể được coi là atomic cả vòng đời CREATE/DROP. Chỉ áp dụng cho instance/database test được xác minh; không chạy với `starter`, `byteme` shared.
- Benchmark phải ghi `schemaSha`, `seedSha`, `dbVersion`, row counts, test account allocation, dataset ID và reset method. Không dùng cùng cart/account chung cho mọi VU trừ khi đang cố tình đo contention.

---

## 9. Yêu cầu phi chức năng và bảo mật

### 9.1. Correctness và data integrity (`NFR-01..03`)

- `NFR-01`: Trong test matrix được phê duyệt, không có **committed invariant violations**, kể cả sau conflict, timeout, deadlock; mọi business rejection không làm đổi database ngoài những thay đổi đã commit hợp lệ.
- `NFR-02`: Không có silent lost update đối với thao tác tăng quantity đã nhận thành công; những PUT với precondition được coi là rejected nếu stale, và không được im lặng ghi đè.
- `NFR-03`: Khách không xem/sửa order/cart của người khác; thông tin snapshot giá/đơn không bị sửa hồi tố.

### 9.2. API reliability (`NFR-04..06`)

- `NFR-04`: Conflict có status/code nhất quán, phân biệt 400 validation, 401/403 auth, 404 missing, 409 business/concurrency conflict, 5xx unexpected; không che mọi lỗi vào một mã.
- `NFR-05`: Deadlock có thể tái xuất; transaction rollback đúng, optional bounded retries có chứng minh an toàn. Không đặt mục tiêu **không có deadlock dưới mọi tải**.
- `NFR-06`: Timeout, retry budget, pool saturation hoặc failure injection không gây trạng thái DB nửa vời.

### 9.3. Performance (`NFR-07..10`)

- `NFR-07`: Sau code, benchmark Pha 1 và Pha 2 trên **cùng Kaggle CPU session/khả năng phần cứng tương đương được ghi manifest**, workload, dataset, seed, server settings và measurement procedure; nếu không thể cùng session, ghi limitation.
- `NFR-08`: Báo cáo success-throughput và HTTP RPS **riêng**, P50/P95/P99, errors theo endpoint/code, CPU/JVM/DB resource metrics và number of repeats/variability. Với checkout, báo `successful orders/s`, không chỉ HTTP RPS.
- `NFR-09`: Không cam kết sẵn P95<50 ms hay RPS>300 trên Kaggle; đặt target sau baseline chính thức và định nghĩa offered load/duration cùng error budget.
- `NFR-10`: Tối ưu read path nếu query count tăng theo N; khi chọn phương án, chứng minh không phá pagination/latency/consistency.

### 9.4. Security/operations (`NFR-11..15`)

- `NFR-11`: Giữ BCrypt cost và JWT RS256 trừ khi có phê duyệt bảo mật; không dùng cache bearer plaintext làm giải pháp mặc định.
- `NFR-12`: Credentials/private PEM, Docker secrets, absolute local paths và các tệp ghi chú cục bộ không nằm trong staged/committed repository. Secret scan phải kiểm tra theo nội dung và lịch sử nếu có rủi ro.
- `NFR-13`: Structured logs/metrics có correlation ID, không chứa JWT/raw password/PII nhạy cảm.
- `NFR-14`: Testcontainers, migrations, resets và benchmark scripts an toàn với data test; commands không destructive trên shared dev database.
- `NFR-15`: Cập nhật OpenAPI, ADR, README hướng dẫn local Docker/Testcontainers và cách chạy test phù hợp Windows Unicode path.

---

## 10. Ma trận kiểm thử và nghiệm thu

### 10.1. Bộ test cần có

| Test ID | Điều kiện | Kết quả nghiệm thu | Loại kiểm thử |
|---|---|---|---|
| TC-01 | 2 checkout tranh food stock=10, mỗi bên qty6 | Tổng successful committed qty ≤10; stock tương ứng; không orphan order | MySQL Testcontainers |
| TC-02 | 50 checkout qty1 vào stock=10, independent carts | Đúng 10 units được commit nếu không có lỗi môi trường/khác; không oversell; mọi rejects rollback | Integration/stress |
| TC-03 | Order gồm 2 món, món thứ hai hết | 0 order mới, không trừ stock của món trước, cart nguyên | Integration |
| TC-04 | Hai checkout cùng cart và user | ≤1 order cùng cart generation; trạng thái giỏ đúng; exception response có contract | Integration concurrency |
| TC-05 | Hai cancel cùng order từ PENDING | 1 transition thành công, stock release once; transaction kia không release | Integration concurrency |
| TC-06 | Employee cancel sau CONFIRMED/PROCESSING | Hợp lệ theo P1; release once; actor/timestamps hợp lệ | API + DB |
| TC-07 | Customer cancel sau CONFIRMED | Bị từ chối 409, stock không đổi | API + DB |
| TC-08 | Confirm cạnh tranh Customer cancel | Kết quả tương đương một order tuần tự: customer không cancel nếu confirm commit trước | Integration concurrency |
| TC-09 | Employee confirm rồi employee cancel | Có thể xảy ra hợp lệ; history giữ confirmedAt/By, cancelledAt | Integration |
| TC-10 | Cart initial1, 5 accepted POST +1 | Final6; nếu conflicts được báo thì final = 1 + accepted increments | Integration concurrency |
| TC-11 | PUT quantity cùng POST increment | Đúng semantics set vs increment theo điểm tuần tự hóa và precondition đã duyệt | Integration concurrency |
| TC-12 | Cart create đầu tiên từ 2 requests | ≤1 cart/user; no internal server error vì unique row race | Integration |
| TC-13 | Add item vs checkout | Không mất update đã ACK; xác định item thuộc trước/sau checkout | Integration concurrency |
| TC-14 | Admin stock absolute PUT vs checkout | Không silently lose accepted updates theo contract OPEN-02 | Integration concurrency |
| TC-15 | Soft-delete Food vs checkout | Không nhận đặt món INACTIVE ở điểm reservation; order đã commit không bị xóa lịch sử | Integration |
| TC-16 | 2 carts có 2 foods đảo thứ tự | Consistency giữ nguyên; deadlock có xử lý/rollback; không promise zero 1213 | Integration repeated |
| TC-17 | Inject runtime error sau trừ một món | Rollback mọi state kể cả order/cart/items/stock | Integration |
| TC-18 | Conflict exceptions | Mapping ApiError đúng code/status; no leaked trace | WebMvc/controller |
| TC-19 | Order list page0/1, filters, role | Output identical, owner isolation, count/sort đúng; không N+1 | Integration SQL trace |
| TC-20 | Search keyword Unicode, `%`, `_`, `!`, category | Semantics trước/sau thống nhất; query plan đo trên dataset scale | Integration + perf |
| TC-21 | Upgrade MySQL P1 schema → P2 | Không mất data; constraints/version available; rollback plan thử | Migration test |
| TC-22 | Fresh install MySQL P2 schema/seed | Tất cả API/tests chạy; checksum consistent | Integration |
| TC-23 | Checkout response lost rồi retry same key (nếu FR-11 duyệt) | Same outcome một lần, payload mismatch conflict | Integration fault injection |
| TC-24 | Baseline regression | `mvn test` theo cấu hình dự án: 90 existing tests pass, không giảm assertion | Regression |
| TC-25 | Application benchmark after implementation | Kaggle P1/P2 same workload/config; per endpoint outcomes + metrics rõ | Final benchmark |

### 10.2. Giải thích lại C01 đến C10 forensic suite

`Phase1ConcurrencyProbe.java` ở branch `TungBeng` là **baseline research**. Nó có thể in `VERIFIED_VIOLATION` và vẫn kết thúc thành công vì mục tiêu ghi nhận hành vi cũ. Vì vậy không thể đặt acceptance “probe cũ 10/10 PASS = Pha 2 hết lỗi” mà không kiểm tra nội dung assertions. Cần **giữ probe làm historic evidence**, tạo suite validation mới trong lúc code, với assertions nghiêm ngặt trên DB final state và HTTP outcomes.

### 10.3. Mức kiểm thử và Definition of Done

Một task implementation chỉ DONE khi: (a) design decision đã được duyệt; (b) code và migration được review; (c) tests mới phù hợp pass trên MySQL thật; (d) 90 regression vẫn pass; (e) không giảm role/ownership/validation; (f) tài liệu/OpenAPI/ADR đồng bộ; (g) có bằng chứng môi trường và command reproducible; (h) không commit secrets; (i) thay đổi được mô tả bằng acceptance mapping; (j) mọi failure còn lại được công khai, không giấu bằng skip/xfail tùy tiện.

Một task **đặc tả** DONE khi: source trace, requirement/edge case, design alternatives, OPEN decisions, AC, owner và phụ thuộc rõ, không cần code.

---

## 11. Backlog triển khai cho lập trình viên

> **Đây là kế hoạch sau khi G0 được duyệt.** Task ID là đề xuất mới để tránh nhầm với P2-00...03 (các nghiên cứu đã thực hiện). Không được tự động bắt đầu theo tài liệu này.

### 11.1. Bảng backlog ưu tiên và phụ thuộc

| Task | Phạm vi / kết quả bàn giao | Yêu cầu | Priority | Complexity | Dependencies | Acceptance |
|---|---|---|---|---|---|---|
| `IMP-00` | Chốt các Open Decisions, ADR về stock/cart/order concurrency và API errors | Tất cả P0 | MUST | M | G0 | Có design matrix và owner approval |
| `IMP-01` | Migration strategy / P1→P2 upgrade/fresh schema/constraints/version fields | FR-06 | MUST | L | IMP-00 | TC-21,22 |
| `IMP-02` | Test-only concurrency harness/assertions đúng nghiệp vụ, không sửa forensic probe gốc | FR-10 | MUST | L | IMP-00 | TC-01..18 chạy/định nghĩa rõ |
| `IMP-03` | Stock reservation + stock release nhất quán, JPA stale/version handling | FR-01 | MUST | XL | IMP-00,01,02 | TC-01,02,03,15,17 |
| `IMP-04` | Cart serialization, first-create race, add/update/remove/clear semantics | FR-02 | MUST | XL | IMP-00,01,02 | TC-04,10,11,12,13 |
| `IMP-05` | Order transition/cancel release-once, actor/timestamps | FR-03 | MUST | L | IMP-03,02,01 | TC-05..09,17 |
| `IMP-06` | Admin food absolute update/precondition or stock adjustment contract | FR-04 | MUST | L | IMP-00,03 | TC-14,15,09 |
| `IMP-07` | Exception mapping, optional bounded retry, error contract tests | FR-05 | MUST | M | IMP-00,03..06 | TC-16,18 |
| `IMP-08` | API/OpenAPI migrations for decisions P0 | FR-04/05/06 | MUST | M | IMP-06,07 | Contract tests |
| `IMP-09` | Order list query plan and N+1 mitigation, correctness tests | FR-07 | SHOULD | L | IMP-02 (SQL harness) | TC-19 |
| `IMP-10` | Search/query plan/index study, implement only if approved after evidence | FR-08 | SHOULD / conditional | M | IMP-01,09? (independent if data ready) | TC-20 |
| `IMP-11` | Security regression, observability/logging, secrets scan | FR-09 | SHOULD | M | IMP-07 | AC-SEC/OBS |
| `IMP-12` | Final CI/test suite, Docker/Testcontainers, migration docs, handoff | FR-10 | MUST | M | IMP-03..11 applicable | TC-24 |
| `IMP-13` | Optional idempotency key design/implementation | FR-11 | COULD | XL | Approval OPEN-03, IMP-04/05 | TC-23 |
| `IMP-14` | Optional tuning/cache experiment | FR-12 | COULD | M/L | Valid profiling evidence | NFR-07..10 |
| `IMP-15` | **Sau khi Pha 2 code hoàn chỉnh:** Kaggle CPU P1 vs P2 comparison; report correctness/performance/limits | NFR-07..10 | MUST cuối dự án | L | IMP-12; optional features complete | TC-25 |

`IMP-02` nên phát triển trước hoặc song song triển khai core, vì test cần mô tả sự thật về behavior. Các task 03 đến 07 cần tích hợp theo increment nhỏ và chạy MySQL regression sau mỗi bước, không viết cả loạt rồi mới chạy tests.

### 11.2. Dependency graph

```mermaid
flowchart TD
    G0[Approve scope + decisions] --> A[IMP-00 Protocol and contracts]
    A --> M[IMP-01 Migration]
    A --> T[IMP-02 Concurrency tests]
    M --> S[IMP-03 Stock protocol]
    T --> S
    M --> C[IMP-04 Cart protocol]
    T --> C
    S --> O[IMP-05 Order cancellation/state]
    S --> ADM[IMP-06 Admin stock]
    O --> E[IMP-07 Error/retry]
    ADM --> E
    E --> API[IMP-08 API/OpenAPI]
    T --> Q[IMP-09 Order list]
    M --> SEARCH[IMP-10 Search if justified]
    E --> OBS[IMP-11 Security/observability]
    API --> QA[IMP-12 Integration and delivery]
    Q --> QA
    SEARCH --> QA
    OBS --> QA
    QA --> BENCH[IMP-15 Kaggle benchmark after code]
    A -. optional .-> IDEMP[IMP-13 Idempotency]
    QA -. optional .-> TUNE[IMP-14 Tuning]
```

### 11.3. Thẻ giao việc chi tiết mẫu (áp dụng cho từng task)

Người code điền trước khi implementation: `Owner`, `Decision approvals`, `What changes`, `What is unchanged`, `Touched files`, `Migration plan`, `Expected exceptions`, `Happy/negative/race cases`, `Test commands`, `Before/after evidence`, `API compatibility`, `Rollback/recovery`, `PR review checklist`. Không coi story đã hoàn thành chỉ vì có code commit.

**IMP-03: Ví dụ thẻ việc ngắn**

- **Input:** `OrderService.create`, `FoodService.reserveStock/releaseStock`, mọi writer Food khác (`updateFood`, `deleteFood`), `FoodRepository`, `Food` entity, `schema.sql`.
- **Output:** reserve/check/status/snapshot trong transaction có thể serialize; giữ stock/order consistency. Thêm test SQL/transaction, không có overselling trong test đã chốt.
- **Cần tránh:** bulk SQL không tăng version; JPA flush stale; nhận stock thiếu nhưng vẫn lưu order; deadlock được coi là lỗi stock; snapshot sai vì Admin đổi giá đồng thời.
- **Gate nghiệm thu:** TC-01/02/03/14/15/17 + regression; không cam kết đạt RPS khi chưa đo Kaggle.

**IMP-04: Ví dụ thẻ việc ngắn**

- **Input:** `CartService`, `CartRepository`, `Cart`/`CartItem`, `OrderService.create/clearCart`.
- **Output:** cart mutation/checkout nhất quán khi đồng thời, kể cả cart chưa tồn tại; giữ semantics POST cộng/PUT set.
- **Cần tránh:** per-item atomic increment trong khi checkout clear toàn giỏ chưa được đồng bộ; lock-order deadlock Cart→Food vs Food→Cart; silently retry PUT tạo lost-update.
- **Gate nghiệm thu:** TC-04/10/11/12/13, ownership tests.

**IMP-05: Ví dụ thẻ việc ngắn**

- **Input:** `OrderService.cancel`, `updateStatus`, `moveTo`, `Order`/`OrderItem`, `FoodService.releaseStock`.
- **Output:** đúng transition table, đúng actor/time, release once.
- **Cần tránh:** restrict employee cancel chỉ PENDING; xóa confirmedAt/By; increment stock hai lần; mất lock-order khi release multiple foods.
- **Gate nghiệm thu:** TC-05..09, 17; mỗi transition conflict có error đúng contract.

---
## 12. Các quyết định còn mở

**Các quyết định sau là G0/G1 blockers; không được để Antigravity tự ý chốt chỉ vì một phương án trông phổ biến.** Người duyệt có thể tick lựa chọn, ghi owner và ngày phê duyệt.

| ID | Câu hỏi bắt buộc | Phương án khuyến nghị để thảo luận | Hệ quả nếu không chốt | Trạng thái |
|---|---|---|---|---|
| `OD-01` | Food dùng atomic SQL, `FOR UPDATE` hay optimistic CAS? Giao thức cho **tất cả** writer là gì? | Candidate: atomic conditional update + version increment nhất quán, hoặc row lock xuyên suốt; đo contention sau | Mixed writers vẫn lost update | `OPEN` |
| `OD-02` | Admin PUT stock absolute yêu cầu precondition từ snapshot người dùng không? | Giữ PUT hiện tại nhưng bổ sung precondition có chính sách legacy; hoặc endpoint delta | Stale admin data có thể ghi đè số đã bán | `OPEN` |
| `OD-03` | Cart dùng parent row lock, per-user lock hay version-based? | Parent cart/user serialization cho add/update/delete/checkout, đánh giá lock order | Atomic increment riêng lẻ không bảo vệ clearCart | `OPEN` |
| `OD-04` | Order status transition dùng row lock hay compare-and-set? | Chọn một giao thức có `affectedRows/lock`, release once và giữ history | Double cancel, stale state | `OPEN` |
| `OD-05` | Ngữ nghĩa Confirm vs Cancel khi chạy sát nhau? | Tuân đúng P1 state machine; chuyển trạng thái được serialize, customer không cancel sau confirm | Test có thể gọi hợp lệ thành bug | `OPEN` |
| `OD-06` | Mã HTTP/code nào cho conflict do version/deadlock/timeout? Có bounded retry không? | Dựa trên ApiError hiện hành; 409 cho business conflicts đã dự đoán, 5xx/503 chỉ khi đúng bản chất và đã duyệt | API compatibility/UX | `OPEN` |
| `OD-07` | Quy trình migration chọn tool nào? | Versioned migrations (cân nhắc Flyway) hoặc SQL thủ công có log version rõ; không cần thêm dependency nếu không đủ lợi ích | Existing DB không nâng cấp đúng | `OPEN` |
| `OD-08` | Page list mục tiêu SQL/count/performance là gì? | Không N+1, giữ total/sort/authorization; query count phải đo, không ép ≤2 | Tối ưu sai/tạo in-memory pagination | `OPEN` |
| `OD-09` | Có thay semantics tìm kiếm tiếng Việt không? | Giữ substring match P1; index/fulltext chỉ sau kiểm thử semantics/EXPLAIN | Kết quả tìm kiếm thay đổi | `OPEN` |
| `OD-10` | Bắt buộc Idempotency-Key ở Pha 2? | Hoãn nếu không phải deliverable đồ án; ghi giới hạn retry. Nếu duyệt, thiết kế lưu key trong DB | Mở scope API/schema | `OPEN` |
| `OD-11` | Mục tiêu SLO/benchmark cuối dự án? | Sau khi P2 code xong, định nghĩa chung workload/error budget và chạy P1/P2 trên Kaggle | KPI giả định khó kiểm chứng | `OPEN` |
| `OD-12` | Cơ chế business stock adjustment có cần nhật ký điều chỉnh? | Nếu quy trình kiểm kê thật cần, dùng audit record/delta riêng; nếu đồ án đơn giản, chỉ version/precondition | Không thể giải thích thay đổi stock | `OPEN` |

### 12.1. Tiêu chuẩn ra quyết định

Mỗi `OD` phải có: quyết định chọn, lý do, phương án loại, impact API/schema, ảnh hưởng P1 compatibility, test chứng minh, độ phức tạp và reviewer. Chọn thiết kế đơn giản nhất đáp ứng invariant; không chọn công nghệ vì tên gọi.

### 12.2. Khuyến nghị để thảo luận, **chưa phải quyết định cuối**

- Layered monolith giữ nguyên.
- Thiết kế coherence tập trung nhất vào **Food + Admin + Cancel** và **Cart + Checkout**, vì sửa riêng từng phương thức dễ tạo lỗi giữa modules.
- Pha 2 MVP nên hoàn tất correctness, regression, migration và tài liệu trước, rồi mới xét query optimization/tuning.
- Giữ Idempotency Key là optional trừ khi rubric đề bài yêu cầu request retry semantics.
- Không chọn Bcrypt offload, Redis/Caffeine, microservices hoặc fulltext mặc định.

---

## 13. Rủi ro và biện pháp kiểm soát

| Risk | Mô tả | Xác suất / tác động | Mitigation / owner |
|---|---|---|---|
| R-01 | Atomic bulk update bỏ qua `@Version`, Hibernate state stale flush đè | Cao/Critical | Review all writer SQL/JPA, version increment + persistence tests; Backend reviewer |
| R-02 | Parent cart locks và food/order locks theo vòng không nhất quán | Trung bình/High | Lock ordering matrix + deadlock traces, bounded retry; Backend |
| R-03 | Chỉ sửa customer cancellation, phá employee cancellation CONFIRMED/PROCESSING | Cao/High | Transition matrix test bắt buộc; QA |
| R-04 | Admin stock PUT stale form ghi đè stock được bán | Cao/High | OD-02 precondition và contract tests; Product/backend |
| R-05 | Thiết kế index/FULLTEXT thay semantics tìm kiếm tiếng Việt | Trung bình/Medium | Corpus equivalence D0/D-large, EXPLAIN; DB |
| R-06 | `JOIN FETCH` collection + pagination tạo duplicates/in-memory page | Cao/High | 2-stage/batch + count/sort tests, query traces; DB |
| R-07 | DDL migration hỏng giữa chừng, không rollback như DML | Trung bình/High | Preflight, DB backup, disposable rehearsals; DB |
| R-08 | 90 tests PASS gây ngộ nhận concurrency đã safe | Cao/High | P2 regression concurrent DB assertions riêng; QA |
| R-09 | Overfit benchmark local, Kaggle khác phần cứng và dataset | Cao/High | Matched P1/P2 Kaggle measurement cuối, raw artifacts; Perf |
| R-10 | Cấu hình k6 dùng chung user gây EMPTY_CART nhiều, méo business throughput | Cao/Medium | Independent-user và contention workloads riêng; Perf |
| R-11 | Private RSA key hoặc token notebook lọt Git | Trung bình/Critical | Allowlist staging, secret scan, local-only paths; Git reviewer |
| R-12 | Người code nhận hai bản đặc tả mâu thuẫn | Cao/High | Một source-of-truth approved, annotate old docs as historical; Owner |
| R-13 | Mở rộng quá nhiều tính năng enterprise, mất thời gian đồ án | Cao/Medium | MoSCoW + OD approval; Owner |
| R-14 | Xử lý mọi lỗi lock thành HTTP 409, che incident thật | Trung bình/High | Exception taxonomy + fault injection; Backend |

---

## 14. Kế hoạch đánh giá sau khi triển khai

**Không chạy benchmark Kaggle để hoàn thành giai đoạn đặc tả này.** Benchmark chính thức là bước đánh giá cuối sau khi code/migration/tests của Pha 2 đã hoàn tất.

### 14.1. Thứ tự đánh giá

1. **Lock code versions:** P1 `510f6415...` và commit P2 cuối cùng; JAR checksum, schema/seed/dataset commit, Java/MySQL/k6 versions.
2. **Functional correctness first:** MySQL Testcontainers, regression 90, new concurrency tests và các edge cases. Không coi RPS cao là thành công nếu oversell/lost update.
3. **Deployment scripts:** Notebook/workflow Kaggle dựng cùng data/config (nếu giới hạn Kaggle phải document và điều chỉnh công bằng). Kaggle không bắt buộc hỗ trợ Docker daemon.
4. **Matched benchmark:** P1/P2 chạy cùng offered load, ramp, duration, VUs, auth/carts distribution, dataset reset, JDK/heap/Tomcat/Hikari config (trừ thay đổi config được thử riêng), warm-up.
5. **Separate workloads:** đọc menu, search, auth, list orders, cart, checkout correctness, mixed designed workload. Phân biệt CPU-heavy auth và read-only.
6. **Repeated measurements:** ít nhất nhiều runs độc lập để ước lượng biến thiên; không chọn peak run. Ghi median/variation/CI khi đủ dữ liệu.
7. **Profiling and ablation:** giải thích hiệu năng và trade-off từng thay đổi (atomic stock, cart lock, query plan); profiler chạy riêng khỏi measurement nếu overhead đáng kể.
8. **Final report:** per endpoint RPS/P50/P95/P99, errors by expected/unexpected, successful orders/s, committed violations 0 trong test scope, CPU/GC/DB/lock, code and schema manifest.

### 14.2. Không được dùng những phép so sánh sau

- `689.81 RPS local` so với `99.48 RPS Kaggle lịch sử` rồi kết luận code tốt hơn 6.9×.
- HTTP login `P50≈62ms` được diễn giải thành CPU-only BCrypt time.
- Global `SHOW STATUS Questions` delta được gọi chính xác là SQL statements cho một request khi có nhiều connection.
- `B6 HTTP RPS` được coi là **successful orders/s**.
- `B7 0% HTTP failures` được coi là 0 business-invariant violations.
- Chọn `50 đến 100 Tomcat threads / 30 đến 50 Hikari` trước khi đo pool waits.

---

## 15. Ma trận truy vết và checklist phê duyệt

### 15.1. Traceability: P1 issue → P2 requirement → test → task

| P1 Finding | P2 Requirement | Acceptance/Test | Implementation task |
|---|---|---|---|
| F-01/F-02 | FR-01, FR-05 | TC-01,02,03,16,17 | IMP-03,07 |
| F-03/F-06 | FR-02 | TC-04,10..13 | IMP-04 |
| F-04 | FR-03 | TC-05..09 | IMP-05 |
| F-05 | FR-04 + OD-02 | TC-14,15 | IMP-06 |
| F-07 | FR-05 | TC-18 | IMP-07/08 |
| F-08 | FR-07 | TC-19 | IMP-09 |
| F-09 | FR-08 | TC-20 | IMP-10 |
| F-10/F-11/F-16 | FR-06 | TC-21/22 | IMP-01 |
| F-12 | FR-11 (optional) | TC-23 | IMP-13 |
| F-13/F-14 | FR-09/12 | NFR-07..11 | IMP-11/14 |
| F-15/F-18 | NFR-07..10 | TC-25 | IMP-15 |
| F-17/F-19 | FR-09/10 | TC-18/24, secret scan | IMP-08/11/12 |

### 15.2. Checklist dành cho chủ dự án

- [ ] Phê duyệt câu hỏi trọng tâm: correctness under concurrency + targeted optimization trên monolith, không làm lại app.
- [ ] Xác nhận 18 API P1 và các semantics customer/employee cancellation theo source.
- [ ] Chốt OD-01..07 tối thiểu trước khi code transaction/migration.
- [ ] Chọn cách bảo vệ admin PUT absolute trong OD-02; ghi rõ yêu cầu backward compatibility.
- [ ] Xác nhận cart mutation/checkout serialization policy, không chỉ sửa addToCart.
- [ ] Chốt error mapping; không giả định tất cả DB deadlock → unhandled HTTP 500.
- [ ] Quyết định migration tool và test upgrade từ schema P1.
- [ ] Chấp nhận query-count target dựa trên N+1 elimination, không bắt buộc 1/2 SQL tuyệt đối.
- [ ] Đánh dấu idempotency/cache/search engine/runtime tuning là optional/conditional.
- [ ] Giao QA giữ probe C01-C10 như historic evidence, xây positive concurrency regression mới.
- [ ] Bàn giao task/AC/owner cho người code; không tự động push lên `master`.
- [ ] Sau khi code hoàn chỉnh mới chạy matched Kaggle CPU benchmark.
- [ ] Ghi nhận version tài liệu phê duyệt, người duyệt, ngày duyệt và commit GitHub tương ứng.

### 15.3. Checklist dành cho Antigravity reviewer

- [ ] Đọc và kiểm tra **từng nhận định `SRC`** bằng code tại commit `6816a78`; ghi exact file:line reference, không lấy tài liệu cũ làm bằng chứng thay thế mã nguồn.
- [ ] Đối chiếu 12 vấn đề ban đầu P1 và 19 findings F-01..19 trong bản này; giữ sự khác nhau giữa verified/reported/inferred.
- [ ] Review kỹ state machine (`PROCESSING`/`SHIPPING`), customer vs employee cancellation, timestamps.
- [ ] Audit toàn bộ Food writers + Cart writers + Order transitions, phân tích lock ordering, persistence context và `@Version`/bulk SQL.
- [ ] Chỉ đề xuất chỉnh sửa **Markdown** cho tài liệu này và handoff; không sửa Java/test/SQL.
- [ ] Chạy kiểm tra liên kết Markdown, mục lục, consistency ID, requirement coverage và traceability.
- [ ] Ghi diff thay đổi + OPEN decisions chưa giải quyết; dừng chờ owner duyệt, chưa commit/push tự động.

---

## 16. Nguồn và giới hạn thẩm định

### 16.1. Nguồn mã nguồn đã đối chiếu trực tiếp (GitHub branch `TungBeng`)

- [OrderService.java](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/src/main/java/org/example/service/OrderService.java): `create`, `cancel`, `confirm`, `updateStatus`, `canMove`, `moveTo`, `list`.
- [FoodService.java](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/src/main/java/org/example/service/FoodService.java): `reserveStock`, `releaseStock`, `updateFood`, `searchFoods`.
- [CartService.java](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/src/main/java/org/example/service/CartService.java): cart CRUD, `getItemsForCheckout`, `clearCart`.
- [OrderRepository.java](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/src/main/java/org/example/repository/OrderRepository.java), [OrderDto.java](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/src/main/java/org/example/dto/OrderDto.java), [FoodRepository.java](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/src/main/java/org/example/repository/FoodRepository.java).
- [schema.sql](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/src/main/resources/db/schema.sql), [Order.java](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/src/main/java/org/example/entity/Order.java), [Cart.java](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/src/main/java/org/example/entity/Cart.java), [CartItem.java](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/src/main/java/org/example/entity/CartItem.java), [OrderStatus.java](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/src/main/java/org/example/entity/OrderStatus.java).
- [GlobalErrors.java](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/src/main/java/org/example/common/GlobalErrors.java), [OrderController.java](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/src/main/java/org/example/controller/OrderController.java).

### 16.2. Tài liệu nghiên cứu hiện có tại GitHub

- [00-handoff.md](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/docs/phase2/00-handoff.md): đề án nền và 18 UC, lưu ý trạng thái benchmark lịch sử khác commit.
- [PHASE2_FINAL_REQUIREMENTS_AND_DESIGN_SPEC.md](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/docs/phase2/PHASE2_FINAL_REQUIREMENTS_AND_DESIGN_SPEC.md) và [PHASE2_DEVELOPER_HANDOFF.md](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/docs/phase2/PHASE2_DEVELOPER_HANDOFF.md): **tài liệu cũ cần hiệu đính**, không dùng làm chân lý khi mâu thuẫn source.
- [concurrency-baseline-report.md](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/docs/phase2/concurrency-baseline-report.md): C01 đến C10 được Antigravity báo cáo, một số nhãn chưa đúng với kết quả được mô tả.
- [performance-baseline-report.md](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/TungBeng/docs/phase2/performance-baseline-report.md): B0 đến B7 đo local, chưa có matching Pha 1/Pha 2 Kaggle CPU sau triển khai.

### 16.3. Giới hạn của bản dự thảo này

Bản đặc tả được biên soạn từ nội dung repository công khai truy cập qua web và báo cáo kỹ thuật bạn đã cung cấp. **Tác giả chưa truy cập môi trường Windows local, chưa chạy lại 90 tests, C01 đến C10, raw JSON k6 hoặc migration mới**, nên giữ nhãn `REP` đúng mức. Cấu trúc Controller/Security/OpenAPI đầy đủ cần Antigravity kiểm tra chéo lần cuối trong workspace khi tạo bản phê duyệt. Mọi phương án thiết kế (SQL, version, index, retry) ở đây là yêu cầu/hướng thiết kế để thẩm định, **không phải thay đổi code đã thực hiện**.

---

**ĐIỂM DỪNG:** Sau khi Antigravity đối chiếu mã nguồn và hiệu đính, tạo phiên bản `REVIEWED_FOR_APPROVAL`. Chủ dự án duyệt `OD` và phạm vi, lúc đó mới chuyển thành `APPROVED_FOR_IMPLEMENTATION`. Không tự động bắt đầu viết code, chạy benchmark Kaggle, commit hoặc push.
