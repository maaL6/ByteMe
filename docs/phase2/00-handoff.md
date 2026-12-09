# BẢN KẾT LUẬN & KẾ HOẠCH TRIỂN KHAI PHA 2

- **Dự án:** ByteMe: Restaurant Ordering System Backend
- **Mục đích:** Tài liệu bàn giao cho nhóm phát triển, làm căn cứ để code, kiểm thử, benchmark và viết báo cáo Pha 2.
**Ngày lập:** 11/11/2026  
**Repository:** https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project  
**Mốc mã nguồn đã kiểm toán tĩnh:** `510f6415b6af535ceec77213f0b0c7d5082123f7`  
**Mốc JAR của benchmark lịch sử:** `ed8be73` (theo báo cáo của nhóm Pha 1).  
**Trạng thái:** BẢN CHỐT PHẠM VI VÀ KẾ HOẠCH PHÁT TRIỂN, **không phải tuyên bố Pha 2 đã hoàn thành**.

> **Đọc mục 1, 2, 6, 7 và 12 trước khi bắt đầu code.** Tài liệu này chọn rõ các công việc bắt buộc và các ứng viên chỉ thực hiện khi được chứng minh. Các kết luận về code là kiểm toán tĩnh; chưa có kết quả chạy JUnit, Testcontainers, profiling hoặc benchmark mới trong lần lập tài liệu này. Tuyệt đối không dùng các mức cải thiện dự kiến làm số liệu thực nghiệm.

---

## 1. KẾT LUẬN CUỐI CÙNG: PHA 2 SẼ LÀM GÌ?

### 1.1. Hướng được chọn

**Xây dựng Pha 2 như một “Performance- and Concurrency-Improved Layered Monolith”** (giữ ứng dụng Spring Boot + MySQL trong một hệ thống; gia cố tính nhất quán giao dịch, đo đạc và tối ưu các đường đi thực sự có điểm nghẽn). Không chia Microservices chỉ để đổi tên kiến trúc.

**Trục đóng góp bắt buộc của Pha 2:**

1. **Correctness under concurrency (P0):** chống bán vượt tồn kho/mất cập nhật, bảo vệ hủy đơn/hoàn kho, đồng bộ hóa checkout cùng giỏ và thay đổi giỏ khi checkout, định nghĩa rõ cách xử lý yêu cầu trùng/lặp và xung đột.
2. **Evidence-based performance (P0):** tái lập baseline trên đúng commit được chọn, thu thập CPU/threads/GC/connection/SQL/lock metrics, tách workload đọc, xác thực và checkout; benchmark trên cấu hình Kaggle CPU được ghi nhận và kiểm soát.
3. **Targeted data/read optimization (P1, có điều kiện):** điều tra N+1 ở danh sách đơn, query plan, kích thước dataset, index; chỉ triển khai biện pháp có lợi ích đo được.
4. **Runtime tuning (P1, có điều kiện):** đánh giá HikariCP/Tomcat/JVM bằng sweep có kiểm soát, không áp cấu hình “tỷ lệ vàng” theo suy đoán.
5. **Documentation & reproducibility (P0):** giữ tương thích API, thêm test, migration, kết quả benchmark, biểu đồ và tài liệu kiến trúc/ADR.

**Không nằm trong phạm vi bắt buộc:** Microservices, Kafka/RabbitMQ, Redis, full CQRS/event sourcing, đổi ngôn ngữ, thay MySQL, xây frontend, thiết kế hệ thống thanh toán trực tuyến, nâng cấp toàn diện authentication. **Caffeine hoặc read model/CQRS nhẹ** chỉ là ứng viên sau khi đo, không phải yêu cầu mặc định.

### 1.2. Tiêu chí để coi Pha 2 hoàn thành

Pha 2 được coi là **đủ điều kiện bàn giao/bảo vệ** khi đồng thời có:

- [ ] Mốc code Pha 1 và Pha 2 có commit hash, build/schema/dataset/config rõ ràng.
- [ ] Pha 1 được tái chạy trên workload dùng để so sánh chính thức (không chỉ dùng số 99 RPS từ JAR khác).
- [ ] Các test concurrency cốt lõi có trước/sau, kiểm tra **bất biến CSDL**, không chỉ HTTP 200.
- [ ] Quy tắc checkout/hủy/hoàn kho đúng khi có cạnh tranh; các xung đột hợp lệ được xử lý theo hợp đồng API.
- [ ] Có profiling tìm ra bottleneck và mô tả **vì sao** mỗi cải tiến được chọn.
- [ ] Có **ít nhất một cải tiến kiến trúc/luồng xử lý được thực hiện thực sự**, không chỉ đổi số thread, và chứng minh tác dụng bằng correctness hoặc benchmark phù hợp.
- [ ] Có thí nghiệm tách tác động từng thay đổi (ablation) và so sánh trên cùng điều kiện phần cứng/workload.
- [ ] Có test hồi quy Pha 1, báo cáo Pha 2, kết luận cả lợi ích và trade-off, hướng dẫn chạy lại.

**Không yêu cầu** mọi endpoint nhanh hơn; không yêu cầu P95 nào cũng dưới 500 ms ở mọi mức tải nếu chưa chứng minh khả thi. Mục tiêu định lượng phải xác định sau baseline chuẩn hóa; báo cáo đầy đủ cả trường hợp cải tiến không giúp hoặc gây giảm hiệu năng.

---

## 2. PHA 1 ĐÃ CÓ GÌ? (KHÔNG CODE LẠI)

### 2.1. Công nghệ và mô hình triển khai

| Thành phần | Hiện trạng ở commit được kiểm toán | Trạng thái |
|---|---|---|
| Java | Java 21 | Xác minh từ `pom.xml` |
| Backend | Spring Boot 3.5.16 + Spring MVC/Tomcat | Xác minh từ `pom.xml` |
| ORM | Spring Data JPA / Hibernate | Xác minh từ `pom.xml`, repositories |
| Database | MySQL 8.4/InnoDB | Schema, compose và test |
| Security | Spring Security, JWT RS256, BCrypt, RBAC | Code SecurityConfiguration, LoginService |
| Phân tầng | API → Service → Repository → DB, thêm platform/security adapters | Code & ArchitectureTest |
| API contract | REST/JSON, OpenAPI tĩnh và Swagger UI | README, `static/openapi.yaml` |
| Đóng gói | Dockerfile + Docker Compose, MySQL volume | `compose.yaml` |
| Tests | Unit, web/API, integration với Testcontainers, ArchUnit, database/security tests | Tồn tại trong `src/test` và có nội dung kiểm tra; **chưa chạy lại** |
| Benchmark | Kaggle CPU + k6 notebook; báo cáo lịch sử | Có file; **khác commit hiện đang phân tích** |

**Sơ đồ tổng quan:**

```mermaid
flowchart TB
    C[Client / k6] --> S[Spring Security / JWT Filter]
    S --> A[REST Controllers]
    A --> B[Business Services]
    B --> R[Spring Data JPA Repositories]
    R --> D[(MySQL/InnoDB)]
    B -.-> P[Auth Ports: PasswordHasher / TokenIssuer]
    P -.-> I[Infrastructure Adapters]
```

Đây chủ yếu là **Layered Monolith kiểu package-by-layer**, có một số thiết kế ports/adapters trong Auth; không cần gọi toàn hệ thống là Hexagonal hoàn chỉnh. `service` có annotation Spring stereotype/transaction, nhưng quy tắc ArchUnit cấm phụ thuộc Spring Web/Data/JPA/JDBC trực tiếp; đây là ranh giới đang được kiểm tra bằng test.

### 2.2. 18 use cases/API đã được triển khai ở Pha 1

| UC | Endpoint | Quyền | Chức năng |
|---|---|---|---|
| UC01 | `POST /api/auth/register` | Public | Đăng ký khách |
| UC02 | `POST /api/auth/token` | Public | Đăng nhập/cấp JWT |
| UC03 | `GET /api/foods` | Public | Xem menu, lọc category |
| UC04 | `GET /api/foods/{id}` | Public | Chi tiết món |
| UC05 | `GET /api/foods/search` | Public | Tìm món theo từ khóa/category |
| UC06 | `POST /api/foods` | ADMIN | Thêm món |
| UC07 | `PUT /api/foods/{id}` | ADMIN | Sửa món/giá/tồn kho |
| UC08 | `DELETE /api/foods/{id}` | ADMIN | Ngừng bán (soft-delete) |
| UC09 | `GET /api/cart` | CUSTOMER | Xem giỏ |
| UC10 | `POST /api/cart/items` | CUSTOMER | Thêm món |
| UC11 | `PUT /api/cart/items/{cartItemId}` | CUSTOMER | Đổi số lượng |
| UC12 | `DELETE /api/cart/items/{cartItemId}` | CUSTOMER | Xóa món khỏi giỏ |
| UC13 | `POST /api/orders` | CUSTOMER | Checkout |
| UC14 | `GET /api/orders/{orderId}` | CUSTOMER/EMPLOYEE | Chi tiết đơn; khách chỉ xem đơn mình |
| UC15 | `DELETE /api/orders/{orderId}` | CUSTOMER | Khách hủy đơn PENDING |
| UC16 | `POST /api/orders/{orderId}/confirm` | EMPLOYEE | Xác nhận đơn |
| UC17 | `PUT /api/orders/{orderId}/status` | EMPLOYEE | Tiến triển/hủy đơn |
| UC18 | `GET /api/orders` | CUSTOMER/EMPLOYEE | Danh sách có lọc, phân trang |

**Giữ nguyên các endpoint và quy tắc phân quyền này**, trừ khi có thay đổi contract được phê duyệt, có migration/test tương thích và cập nhật OpenAPI. Lưu ý README gắn UC18 với EMPLOYEE nhưng `SecurityConfiguration` và `OrderService.list()` cũng cho CUSTOMER xem danh sách của chính mình.

### 2.3. Những quy tắc nghiệp vụ tốt đã tồn tại

- DINE_IN có `tableNumber`, nhận CASH/BANK_TRANSFER; DELIVERY có tên/số điện thoại/địa chỉ nhận, nhận COD/BANK_TRANSFER.
- Checkout đọc món từ **giỏ hàng trong DB**, không tin giá/số lượng do client tự khai trong order request; lấy snapshot tên/giá cho `order_items`.
- Tổng tiền tính `BigDecimal` từ snapshot `unitPrice × quantity`, không dùng số thực dấu phẩy động và **không lưu tổng tiền riêng trong `orders`**.
- `OrderService.create()` có `@Transactional` cho chuỗi đọc giỏ → trừ kho → lưu order/items → xóa giỏ; rollback cơ bản đã có integration test.
- Hủy hợp lệ hoàn kho và giữ lịch sử Order; chuyển trạng thái theo máy trạng thái.
- `GET /api/cart` không tạo giỏ khi chưa có; `CartService.toCartDto()` lấy Food theo danh sách IDs thay vì một truy vấn Food cho mỗi item.
- Nhiều đường đọc đã có `@Transactional(readOnly=true)`: FoodService, CartService, OrderService.
- **`spring.jpa.open-in-view: false` đã có**; không được ghi “tắt OSIV” là đóng góp mới.
- Auth đã tách `PasswordHasher`, `TokenIssuer`, `AccountRepository`; `LoginService` không bao cả BCrypt trong một transaction đọc DB kéo dài.
- Schema có các ràng buộc PK, FK, UNIQUE quan trọng. Bảng `users` có nhiều CHECK; các bảng Food/Cart/Order ở Pha 1 còn hạn chế CHECK.

### 2.4. Bảy bảng nghiệp vụ và dữ liệu seed

`users`, `categories`, `foods`, `carts`, `cart_items`, `orders`, `order_items`.

Seed gốc: **8 users, 6 categories, 18 foods, 5 carts, 6 cart_items, 8 orders, 16 order_items**. Các bản ghi seed rất ít; không dùng D0 đơn lẻ để kết luận index/cache có ích khi dữ liệu lớn.

### 2.5. Tình trạng đáp ứng yêu cầu Pha 1

| Yêu cầu giảng viên | Kết luận | Giải thích |
|---|---|---|
| REST/JSON POST, GET, DELETE | Có trong mã nguồn | Controller + OpenAPI |
| Swagger/OpenAPI | Có | Tệp OpenAPI tĩnh và cấu hình Swagger UI |
| API → business → data layer | Có | `ArchitectureTest` định nghĩa dependency constraints |
| Business không import thư viện web/DB trực tiếp | Có quy tắc ArchUnit và thiết kế phù hợp ở code đã kiểm tra | Cần chạy `mvn test` để xác nhận bản build hiện tại |
| Repository qua ORM | Có | Spring Data JPA |
| Login & GET/POST protected bằng filter | Có | Spring Security filter chains và RBAC |
| Docker | Có | Dockerfile/Compose |
| GitHub/README | Có | Repo public, README, docs |
| Load testing Kaggle CPU | Có báo cáo lịch sử | Chưa đủ làm benchmark chính thức cho commit khác |

**Kết luận Pha 1:** nền tảng **đủ chức năng để phát triển tiếp, không xây lại từ đầu**; chưa thể nói toàn bộ test đang PASS vì chưa chạy kiểm chứng trong lần audit này.

---

## 3. VẤN ĐỀ TRỌNG YẾU CỦA PHA 1: BẢNG CHỐT PHÁT HIỆN

**Nhãn bằng chứng:** `CODE` = xác nhận từ đường đi mã nguồn; `DOC` = tác giả Pha 1 đã nêu trong tài liệu; `MEASURE` = có số đo lịch sử (có giới hạn); `HYP` = rủi ro hoặc lợi ích cần đo.

| ID | Vấn đề | Bằng chứng | Mức | Hành động của Pha 2 |
|---|---|---|---|---|
| GAP-01 | Check rồi trừ `Food.stockQuantity` trong entity; thiếu bảo vệ lost update khi checkout song song | CODE + DOC | **P0** | Thí nghiệm tái hiện → chọn atomic update/locking/optimistic tùy trade-off → kiểm tra bảo toàn kho |
| GAP-02 | Hai hủy đơn có thể cùng đọc trạng thái trước khi hoàn kho | CODE + DOC | **P0** | Bảo đảm một lần chuyển sang CANCELLED chỉ được hoàn kho đúng một lần |
| GAP-03 | Hai checkout cùng giỏ và checkout chạy cùng cập nhật giỏ chưa được tuần tự hóa | CODE + DOC | **P0** | Thiết kế điểm đồng bộ cho giỏ/checkout và chính sách duplicate/retry |
| GAP-04 | Admin PUT tồn kho đồng thời với checkout có thể mất cập nhật | CODE + DOC | **P0** | Thống nhất chính sách lock/version trên **mọi đường ghi tồn kho** |
| GAP-05 | Cart quantity tăng đồng thời có thể lost update; tạo giỏ lần đầu có thể đụng UNIQUE | CODE + HYP | **P1** | Kiểm thử, làm rõ contract `409`/retry; bảo vệ nếu vi phạm nghiệp vụ |
| GAP-06 | `OrderService.list` map `OrderDto.fromEntity` duyệt `order.items` LAZY trên từng Order | CODE + HYP | **P1** | Đếm SQL theo page size; thử batch/two-stage fetch/projection nếu N+1 đáng kể |
| GAP-07 | Search `LOWER(..) LIKE '%keyword%'` khó tận dụng B-tree thông thường | CODE + HYP | **P1** | EXPLAIN với D0/D1/D2/D3; chỉ đổi query/index nếu có lợi |
| GAP-08 | Baseline k6 không có write/checkout, login lặp ~25% request | CODE notebook + MEASURE | **P0** | Giữ workload gốc làm B0; bổ sung Auth/Read/Order/Mixed/Contention |
| GAP-09 | Benchmark lịch sử build từ `ed8be73`; source được kiểm toán là `510f6415` | DOC | **P0** | Chọn commit nền, benchmark lại chính commit đó |
| GAP-10 | Thiếu server-side CPU/GC/DB metrics; không biết bottleneck thật | DOC + HYP | **P0** | Instrument & profile trước khi tuning |
| GAP-11 | Seed gốc chỉ 18 Foods, 8 Orders | CODE + DOC | **P1** | Bộ dữ liệu kích thước cố định, sinh được và reset được |
| GAP-12 | Không có migration versioned cho thay đổi DDL | CODE + DOC | **P1** | DDL/migration rõ, test schema từ DB mới và DB nâng cấp |
| GAP-13 | FoodDto chứa cả tồn kho; cache toàn DTO dễ stale | CODE + HYP | **P2** | Nếu cache: đặc tả độ mới, xóa cache, race tests, không dùng cache quyết định checkout |
| GAP-14 | `GlobalErrors` có pessimistic lock handler nhưng chưa có optimistic lock handler chuyên biệt | CODE | **P1 nếu chọn optimistic** | Định nghĩa và test response conflict tương ứng |
| GAP-15 | Rate limiter có `synchronized` và Map chung | CODE + HYP | **P2** | Chỉ tối ưu nếu profiling chứng minh tranh chấp đáng kể |
| GAP-16 | Thiếu rõ ràng về retry sau response timeout đã commit | CODE/API contract + HYP | **P1** | Chốt nhu cầu idempotency-key và semantics của client retry |

**Cấm suy luận quá mức:** Từ code có thể nói *tồn tại đường đi có nguy cơ*; để nói *đã tái hiện bug, tăng X%, giảm Y ms* cần log/test hoặc benchmark mới. Với GAP-01..04, tài liệu Pha 1 cũng xác nhận đó là giới hạn đã để dành cho Pha 2, nên đây là mục tiêu hợp lý nhất.

---

## 4. CÁC BẤT BIẾN NGHIỆP VỤ KHÔNG ĐƯỢC PHÁ VỠ

Nhóm phải thống nhất các bất biến trước khi sửa code. Các quy tắc sau là mục tiêu acceptance; nếu có trường hợp nghiệp vụ khác, phải ghi ADR và test trước.

1. **Bảo toàn tồn kho:** với mỗi food, `stock_after = stock_before - tổng quantity của các checkout commit hợp lệ + tổng quantity của các lần hủy được hoàn hợp lệ + thay đổi tồn kho do Admin`. Phải truy vết các lần Admin điều chỉnh trong bài test; **không đủ chỉ kiểm tra stock >= 0**.
2. **Không bán vượt kho:** tổng lượng đã đặt thành công chưa hoàn không vượt nguồn hàng được phân bổ; test cạnh tranh `stock=10, 100 khách mỗi người đặt 1 suất` phải không có >10 suất được commit thành công nếu không nạp thêm hàng.
3. **Atomic checkout:** một order thành công phải có đủ items, snapshot giá, trừ kho và dọn giỏ đồng nhất; transaction thất bại không được để lại nửa đơn hay mất hàng.
4. **Hủy đúng một lần:** một lần chuyển trạng thái hợp lệ sang CANCELLED hoàn kho đúng một lần. Yêu cầu hủy lặp phải không hoàn kho thêm (có thể 200 idempotent hoặc 409 theo hợp đồng đã chọn, phải thống nhất).
5. **Chuyển trạng thái hợp lệ:** chỉ các cạnh hiện cho phép trong `OrderService.canMove()`; cập nhật đồng thời không tạo trạng thái/timestamps mâu thuẫn.
6. **Giỏ hàng và checkout:** checkout phải có một snapshot giỏ xác định; thao tác add/update/delete chạy đồng thời không được bị âm thầm mất; chính sách **serialize**, **409 + retry** hoặc **version** phải được ghi rõ.
7. **Giá và dữ liệu lịch sử:** `OrderItem.foodName` và `unitPrice` bất biến sau khi đặt; tổng tiền từ snapshot.
8. **Phân quyền và dữ liệu riêng:** CUSTOMER không đọc/đổi đơn của người khác, EMPLOYEE không được quyền ADMIN, người không xác thực không thực hiện hành động protected.
9. **Độ đúng đắn > throughput:** không được làm giảm số validation, hạ BCrypt cost, bỏ transaction hay bỏ khóa/foreign key chỉ để benchmark đẹp.
10. **Tính tương thích:** API và HTTP status hiện hành được giữ hoặc thay đổi bằng một ADR, OpenAPI và regression tests.

### 4.1. Lựa chọn chiến lược đồng thời: chốt bằng ADR trước khi code

**Ứng viên ưu tiên để thử nghiệm, KHÔNG áp dụng mù quáng:**

- Stock: atomic conditional SQL `UPDATE foods SET stock_quantity = stock_quantity - :qty WHERE id = :id AND stock_quantity >= :qty AND status = 'ACTIVE'` và xác minh `affectedRows == 1`; hoặc `SELECT ... FOR UPDATE`; hoặc `@Version` + xử lý conflict/retry. Đây là **pseudocode có điều kiện**, cần xác nhận JPA persistence-context đồng bộ đúng sau bulk update; không copy thẳng rồi trả DTO cũ từ managed entity.
- Cart/checkout: lock row giỏ trước khi đọc items **theo một thứ tự nhất quán**, hoặc version/compare-and-swap; xử lý trường hợp giỏ chưa tồn tại; tất cả thao tác mutating cart phải tuân theo cùng giao thức. Khóa giỏ chỉ trong checkout nhưng không khóa add/update/delete thì chưa đủ.
- Cancellation: lock order hoặc conditional state transition; cần đảm bảo kiểm tra/chuyển trạng thái và hoàn kho cùng transaction, không hoàn kho hai lần; phải tính thứ tự khóa order/food/cart trên toàn hệ thống.
- Admin stock change: xác định **set giá trị tuyệt đối** hay **điều chỉnh delta** khi có checkout đồng thời; nếu admin gửi giá trị tuyệt đối, cần version check hoặc chính sách tuần tự hóa rõ.
- Retry: có thể dùng response 409 khi xung đột; retry có backoff và giới hạn; không retry mù request checkout nếu kết quả commit còn chưa rõ. Nếu thêm `Idempotency-Key`, ràng buộc khóa theo user + key, payload fingerprint, lưu kết quả atomically với order và quy tắc hết hạn/duplicate.

**Các vấn đề cần kiểm soát:** flush order/items có thể tạo FK shared locks trước khi cập nhật Food; chỉ sắp xếp theo `foodId` không đảm bảo zero deadlock toàn hệ thống. Theo dõi MySQL deadlock log; cho phép lỗi conflict có kiểm soát, nhưng **không cho phép sai dữ liệu**.

---

## 5. PHA 2 SẼ DÙNG KIẾN TRÚC NÀO?

### 5.1. Quyết định kiến trúc đề xuất

**Mặc định:** giữ **Optimized Layered Monolith**. Không refactor toàn bộ package trước khi đo. Sử dụng cải tiến **transaction protocol + data-access queries + instrumentation** trong kiến trúc hiện tại; bổ sung các interface/adapter chỉ khi giúp bảo vệ ranh giới hoặc kiểm thử.

```mermaid
flowchart TB
  C[HTTP clients / k6] --> SEC[Spring Security]
  SEC --> API[Controllers - giữ API contract]
  API --> SV[Business Services - transaction boundary]
  SV --> CART[Cart concurrency policy]
  SV --> ORD[Order state/checkout policy]
  SV --> FOOD[Stock consistency policy]
  CART --> DB[(MySQL InnoDB)]
  ORD --> DB
  FOOD --> DB
  API --> READ[Read queries / projections - nếu được chọn]
  READ --> DB
  API -.-> CACHE[Selective cache - chỉ khi đo chứng minh]
  CACHE -.-> READ
  OBS[Metrics / tracing / profiling] -.-> SV
  OBS -.-> DB
```

**Đây là sơ đồ mục tiêu có các thành phần tùy chọn (nét đứt).** Không được mô tả cache/projections là đã triển khai chỉ vì có trong sơ đồ.

### 5.2. Khi nào mới chọn thêm các kiến trúc khác?

| Ứng viên | Chỉ chọn khi | Không chọn nếu | Cách chứng minh |
|---|---|---|---|
| Modular Monolith / package-by-feature | Phát hiện coupling cản trở thay đổi/test và có yêu cầu rõ về module boundary | Chỉ để đổi tên thư mục | Dependency tests, change impact, regression |
| Read model / “CQRS nhẹ” | `GET /orders` tốn nhiều SQL/ORM hydrate hoặc API đọc không cần full aggregate | Read path hiện tại nhanh và đơn giản | SQL count, allocation, latency trước/sau |
| Caffeine cache | Read-heavy có DB cost đáng kể; độ mới của dữ liệu được đặc tả | 18 món/ít đọc, cache invalidation quá phức tạp | Hit ratio, RPS, P95, stale-data tests |
| Composite index / search optimization | EXPLAIN và workload dữ liệu lớn chứng minh scan tốn thời gian | Bảng nhỏ, index tăng chi phí ghi mà không giúp đọc | Query plans + latency + write penalty |
| Thread/Hikari tuning | Metrics cho thấy queue, pool wait, contention | Chỉ dựa 4 vCPU để đoán con số tối ưu | Parameter sweep + stable load |
| Microservices / Kafka / Redis | Có nhu cầu tổ chức/vận hành độc lập hoặc tính năng thực sự đòi hỏi | Single-restaurant trên một Kaggle CPU | ADR, đo overhead, operational complexity |

**Chốt:** Pha 2 không phải “bắt buộc dùng cả Caffeine + CQRS + Hexagonal + Microservices”. Một thiết kế nhỏ, đúng, có trước/sau tốt hơn nhiều thay đổi không chứng minh được.

---

## 6. BACKLOG TRIỂN KHAI: NHÓM CODE THEO THỨ TỰ NÀY

### 6.1. Bảng nhiệm vụ và điều kiện bắt đầu

| Mã | Ưu tiên | Đầu việc | Bắt đầu khi | Deliverables |
|---|---|---|---|---|
| P2-00 | **P0** | Chốt baseline SHA, diff từ `ed8be73` → `510f6415`, giữ nhánh tag P1 | Ngay | `baseline-manifest.md`, tag/commit |
| P2-01 | **P0** | Build/test baseline, snapshot schema, script reset DB | P2-00 | Test report, reset scripts |
| P2-02 | **P0** | Viết concurrency regression tests **trên code P1 chưa sửa** | P2-01 | C01 đến C10 kèm DB assertions |
| P2-03 | **P0** | Đo baseline Kaggle và profiling Auth/Read/Write | P2-01 | Notebook/script/log raw, metrics, dashboard/CSV |
| P2-04 | **P0** | Thiết kế + implement cơ chế consistency cho stock/checkout/cancel/cart | P2-02 + ADR | Code, migration nếu có, test PASS |
| P2-05 | **P0** | Rerun correctness, workload checkout sau P2-04 | P2-04 | Before/after invariant, conflicts, TPS/P95 |
| P2-06 | **P1** | Kiểm chứng N+1 `GET /orders`; tối ưu read path nếu cần | P2-03 | SQL scaling, fix, regression, benchmark |
| P2-07 | **P1** | `EXPLAIN ANALYZE`, index/search nếu cần | P2-03 + datasets D1-D3 | Query plans, migrations, trade-off |
| P2-08 | **P1** | Thread/Hikari/JVM tuning có kiểm soát | P2-03 | Parameter sweep, quyết định giữ/đổi |
| P2-09 | **P2** | Selective caching nếu chứng minh lợi ích | P2-03, P2-06 | Cache contract + freshness tests + ablation |
| P2-10 | **P0** | Benchmark P1/P2 công bằng + ablation | Các hạng mục được chọn | Result bundle, graphs, kết luận |
| P2-11 | **P0** | Cập nhật OpenAPI/README/docs/ADR, checklist nộp | Trong suốt dự án | Hướng dẫn chạy, report, commit history |

**P0 là bắt buộc**, P1 bắt buộc **điều tra** nhưng không bắt buộc code tối ưu nếu số đo không cho thấy lợi ích, P2 hoàn toàn tùy chọn. Không làm P2-09 để “làm đủ công nghệ”.

### 6.2. Chi tiết task để giao cho lập trình viên

#### P2-00: Khóa phạm vi, commit và môi trường

**Việc làm:**

- Chọn `510f6415...` làm *development baseline* **nếu** build/test của mốc này đạt; hoặc chốt commit khác có lý do. Tạo tag ví dụ `p1-frozen-for-phase2` trỏ chính xác commit được chọn.
- Xem diff `ed8be73..510f6415` (không gộp những thay đổi trong khoảng này thành đóng góp P2).
- Ghi Java/MySQL/k6, Maven dependencies và sha256 của JAR, schema.sql, seed.sql, load script.
- Viết `docs/phase2/baseline-manifest.md`: commit, build flags, JVM, MySQL, dataset, script, hardware.

**Done:** người khác checkout đúng commit/build và biết khác gì so với JAR lịch sử.

#### P2-01: Chuẩn hóa công cụ kiểm thử/tái lập

**Việc làm:**

- Chạy `./mvnw test` (Windows: `.\mvnw.cmd test`) với Docker đang chạy cho Testcontainers; lưu bản tóm tắt.
- Đảm bảo DB test được reset giữa các lượt; seed gốc không idempotent, không chạy lặp trên DB có dữ liệu.
- Xây scripts setup, readiness, DB reset, test start/stop, metrics collection, artifact export; xử lý lỗi sớm.
- Mọi chỉnh sửa schema phải có migration đánh số, không dựa chỉ vào `CREATE TABLE IF NOT EXISTS`.

**Done:** build/test/reload DB chạy được theo hướng dẫn không phải sửa tay script.

#### P2-02: Bộ test correctness trước khi sửa

**Bắt buộc có tối thiểu:**

| Test ID | Setup | Khẳng định sau khi các thread kết thúc |
|---|---|---|
| C01 | 100 khách độc lập, mỗi giỏ 1 suất, stock=10 | Số suất commit ≤10, conservation đúng, không có order hỏng |
| C02 | 10 đến 20 checkout đồng thời trên **một giỏ** | Không có hai đơn commit ngoài ý muốn; giỏ/stock nhất quán |
| C03 | Hai cancel cùng order PENDING | Chỉ hoàn kho 1 lần; terminal state đúng |
| C04 | Cancel vs confirm / status | Không mất transition, timestamp hợp lệ |
| C05 | Admin điều chỉnh stock vs checkout | Kết quả theo đúng chính sách ghi đã công bố |
| C06 | Add/update/remove cart vs checkout | Không mất quantity âm thầm, hoặc conflict theo contract |
| C07 | Hai giỏ có thứ tự items đảo nhau | Không sai dữ liệu dù deadlock/conflict xảy ra; có log để phân tích |
| C08 | Inject lỗi giữa checkout | Rollback order/items/stock/cart |
| C09 | Retry cùng một checkout sau response timeout giả lập | Không duplicate order nếu chọn idempotency semantics; nếu không có key phải ghi rõ client behavior |
| C10 | Hai cập nhật cùng cart item | Quantity và conflict phù hợp với policy |

**Kỹ thuật:** dùng Testcontainers MySQL thật; mỗi worker phải dùng transaction/connection độc lập; đồng bộ điểm xuất phát bằng CountDownLatch/CyclicBarrier nếu thích hợp; tránh chia sẻ cùng EntityManager hoặc transaction trong một thread cha. Test chạy lặp nhiều lần; random timing chỉ bổ sung, không thay thế lịch điều phối deterministic. Kiểm tra DB sau test bằng JDBC trong transaction riêng.

**Done:** có bằng chứng **P1 trước sửa**: pass/fail + SQL/transaction trace tối thiểu; lưu cả trường hợp test không tái hiện lỗi (không bịa bug).

#### P2-03: Profiling baseline Pha 1

**Đầu việc:**

- Giữ **B0 Legacy** giống workload lịch sử để đối chiếu (4 calls/iteration và sleep 0.1s).
- Thêm workload B1 Menu, B2 Search, B3 Auth, B4 Order list, B5 Checkout, B6 Mixed, B7 Hot-stock contention.
- Đo trên Kaggle CPU: `pidstat`, `mpstat`, `/sys/fs/cgroup/cpu.stat`, JFR/GC logs, Hikari metrics, Tomcat busy/current, Hibernate SQL count, MySQL `performance_schema`/lock waits, `EXPLAIN ANALYZE`.
- Nếu k6 cùng host với MySQL/JVM, đo CPU của k6 riêng; đảm bảo load generator không thành bottleneck (nếu có, ghi giới hạn và cân nhắc phương án benchmark phù hợp).

**Done:** có bảng giả thuyết `h1..hN` gồm metric và quyết định **confirmed / rejected / inconclusive**, không chỉ “P95 cao do CPU”.

#### P2-04: Correctness-focused transaction design

**Công việc triển khai theo ADR:**

1. Chuẩn hóa giao thức truy cập giỏ khi checkout và khi add/update/delete; xử lý giỏ chưa có.
2. Bảo vệ trừ tồn kho đúng khi 2 transaction đặt cùng món; giao thức dùng chung với Admin chỉnh tồn kho và khi hoàn kho.
3. Bảo vệ state transition và hoàn kho đồng thời; giữ đúng timestamps và order snapshots.
4. Chuẩn hóa lock ordering giữa cart/order/food/foreign key; xử lý conflict/deadlock có kiểm soát.
5. Nếu dùng bulk update, xử lý vấn đề **JPA entity stale trong persistence context**; kiểm tra giá snapshot và transaction boundaries.
6. Quyết định rạch ròi về idempotency, retry và HTTP status/code; cập nhật OpenAPI nếu bổ sung header/field.

**File dự kiến:** `service/OrderService.java`, `CartService.java`, `FoodService.java`, `repository/CartRepository.java`, `OrderRepository.java`, `FoodRepository.java`, `entity/Food.java`, `entity/Order.java`, `common/GlobalErrors.java`, migration, tests. Danh sách là phạm vi rà soát, không phải lệnh phải sửa toàn bộ.

**Done:** C01 đến C10 pass theo contract; regression PASS; không chấp nhận “zero deadlock” là tiêu chuẩn, thay bằng **zero corruption + bounded handling of contention**.

#### P2-06: Read-path/N+1 optimization

**Đường đi nghi vấn có cơ sở:** `OrderService.list()` → `OrderRepository.search()` (paged) → `OrderDto.fromEntity()` → `order.getItems()` LAZY. Đếm SQL với page size 1, 5, 20, 50. So sánh:

- Original LAZY loading.
- Hibernate batch fetching (nếu phù hợp).
- Two-stage page of order IDs, fetch details via batch.
- DTO projection/read query tránh hydrate entity không cần thiết.

**Không dùng `JOIN FETCH` collection kết hợp pagination một cách ngây thơ** vì có thể phân trang trong memory. Test đúng thứ tự, totalElements, phân quyền và item snapshot.

**Done:** có số SQL/request, CPU/allocation, latency trước/sau; nếu lợi ích không đáng kể thì ghi “không triển khai”.

#### P2-07: Query & schema optimization

- `FoodRepository.searchActive()` dùng `%keyword%` và `LOWER`; kiểm tra với dữ liệu tăng.
- `orders` lọc `userId`, `status`, `orderType`, sắp xếp `createdAt, id`; EXPLAIN theo từng query thực tế và tỷ lệ dữ liệu.
- Xem xét index phù hợp và chi phí ghi; các FK có thể đã có index tự động, không tạo trùng.
- Xem CHECK cho `foods.stock_quantity`, `cart_items.quantity`, `order_items.quantity`, nếu tương thích hiện trạng và migration an toàn.
- Ghi migration SQL và so sánh DB schema từ đầu với nâng cấp DB hiện tại.

**Done:** mỗi index/ràng buộc mới có mục đích, query plan, benchmark hoặc correctness test tương ứng.

#### P2-08: Cấu hình runtime

- **Đừng** áp ngay `Tomcat 40`, `Hikari 12`, heap 6GB. Đó chỉ là giả thuyết.
- Đo baseline rồi thử **một biến mỗi lượt**: Hikari pool (ví dụ 10/20/35/50), Tomcat threads (24/50/100/200), heap/GC chỉ thử nếu JFR chỉ ra vấn đề.
- Đo active/pending/connection acquire, thread busy, context switches, CPU, P95/P99, RPS; ghi cả throughput khi tải tăng lẫn ổn định.
- `open-in-view=false` đã có. Không liệt kê là code cải tiến.

**Done:** có tập kết quả và lựa chọn giữ/đổi cấu hình; không tuyên bố tối ưu tuyệt đối.

#### P2-09: Cache tùy chọn

- `FoodDto` có `stockQuantity`, `price`, `status`; cache cả DTO đồng nghĩa phải xử lý dữ liệu cũ khi checkout/cancel/admin update.
- So sánh không-cache, cache metadata tĩnh có chọn lọc, full DTO có TTL/invalidation (nếu cho phép), hoặc query optimization.
- Đo read DB cost, cache hit/miss, stale-data windows, CPU/RAM, throughput và write penalty.
- **Không dùng cache làm căn cứ cuối cùng để trừ kho**; commit phải dựa MySQL/transaction chính xác.
- Event `AFTER_COMMIT` không tự bảo đảm không còn race giữa miss/load và invalidation.

**Done:** lợi ích rõ trên workload liên quan và freshness contract được kiểm thử; nếu không thì bỏ cache.

---

## 7. BENCHMARK: QUY TRÌNH ĐO CHÍNH THỨC TRƯỚC/SAU

### 7.1. Phân biệt baseline lịch sử và baseline chính thức

**Lịch sử 26/10/2026** (chỉ làm mốc tham khảo):

| Chỉ số | Báo cáo lịch sử |
|---|---:|
| JAR commit | `ed8be73` |
| Kaggle | 4 vCPU, 30GB RAM; MySQL + Java + k6 cùng host |
| JVM | `-Xms2g -Xmx6g` |
| Hikari/Tomcat | 50 connections / 200 max threads |
| k6 stages | 30s→50 VUs; 60s→200; 60s→500; 30s→0 |
| Request/iteration | GET menu, GET search, GET cart, POST login |
| Total requests / iterations | 18,029 / 4,507 |
| HTTP RPS trung bình | 99.477 |
| HTTP duration avg / p50 / p90 | 2.2s / ~1.15s / 7.33s |
| HTTP p95 / p99 | ~8.55 đến 8.56s / 10.02s |
| HTTP failed | 0% (theo k6) |
| Iteration p95 | 18.58s |
| Ngưỡng đặt ra | HTTP p95 <500ms, p99 <1,200ms; rate lỗi <1% |

**Lưu ý:** `README` lịch sử ghi log `server.log`, nhưng file log không được lưu trong thư mục kết quả commit đã kiểm toán. `k6-summary.txt` khác với raw time-series. Không có CPU/JFR/MySQL metrics, nên **không xác định nguyên nhân nghẽn chỉ từ bảng trên**.

Trong notebook: `setup()` cấp một JWT trước; mỗi iteration gọi 3 GET + 1 POST login, rồi `sleep(0.1)`. Có 4.507 iterations → 4×4.507 + 1 = 18.029 HTTP requests. Notebook đặt `AUTH_LOGIN_EMAIL_LIMIT/IP_LIMIT = 1000000`; benchmark này không kiểm tra rate limiter trong cấu hình mặc định.

**Baseline chính thức Pha 2 = chạy lại commit Pha 1 được chọn với đúng workload mới, cùng môi trường với Pha 2.** Không so sánh P2 test checkout với P1 lịch sử không có checkout; không so một run trên máy khác loại rồi khẳng định cải thiện.

### 7.2. Cấu hình đo phải lưu cho từng run

Lưu ít nhất: `git_sha`, `jar_sha256`, `schema_sha256`, `seed_sha256`, `java -version`, `mysqld --version`, `k6 version`, `/proc/cpuinfo`, `lscpu`, cgroup quota (`cpu.max` hoặc v1), `free -m`, JVM flags, Hikari/Tomcat settings, MySQL buffers/transaction isolation, `workload`, `dataset`, `arrival_rate/VUs`, warm-up, duration, repetition number, UTC timestamps, bộ lọc response, DB reset hash.

Mỗi run ghi manifest JSON/CSV; không chỉ chụp màn hình notebook.

### 7.3. Bộ workload chuẩn hóa

| Scenario | Mục tiêu | Yêu cầu dữ liệu | Metric nổi bật |
|---|---|---|---|
| B0 Legacy | Đối chiếu bài đo P1 cũ | Seed D0 | RPS, per-endpoint P95, CPU crypto |
| B1 Catalog | Đọc menu | D0 đến D3 | read RPS, DB SQL, p95 |
| B2 Search | Query/filter theo quy mô | D0 đến D3, đa dạng keyword | EXPLAIN, rows scanned, p95 |
| B3 Authentication | Đo BCrypt/RSA/filter | Tài khoản fixture; không vượt limit ngoài chủ đích | CPU time/auth, latency, reject counts |
| B4 Order List | N+1/paging | D1 đến D3 | SQL/request, page P95, correctness |
| B5 Checkout | Đặt hàng thực tế | Mỗi VU có tài khoản/giỏ chuẩn bị trước | committed orders/s, stock invariants |
| B6 Mixed | Hành vi phối hợp hợp lý | Workload tỷ lệ được công bố, không nói là khảo sát | capacity curve, endpoint P95 |
| B7 Hot-Stock | Tranh chấp cùng Food | Có stock hữu hạn, user độc lập | success/conflict/deadlock, lock waits |
| B8 Stability (nếu thời gian cho phép) | Tải ổn định lâu | Dữ liệu reset được | memory/GC drift, failures |

**D0:** seed nguyên bản. **D1/D2/D3:** dữ liệu *nghiên cứu tự sinh*, ví dụ lần lượt 100/1k/10k Foods và 1k/10k/100k Orders. Đây là **mức đề xuất**, không khẳng định đã tồn tại hoặc đại diện khảo sát thực tế. Dùng random seed cố định, phân phối hot/cold foods và số items/order đã định nghĩa; không làm seed thay đổi giữa P1/P2.

**Lưu ý kiểm thử ghi:** nếu liên tục checkout cùng một tập giỏ hữu hạn, các iteration sau sẽ gặp EMPTY_CART/hết stock và làm sai so sánh. Phải chuẩn bị user/giỏ theo lần lặp hoặc reset dữ liệu theo pha; tách rõ business conflicts dự kiến với lỗi hệ thống.

### 7.4. Metrics và định nghĩa

**Client:** request count; offered arrival rate; achieved throughput; P50/P90/P95/P99 theo endpoint và **theo một mức tải ổn định**; timeouts; status distribution; error body; checks về dữ liệu.

**Nghiệp vụ:** committed orders/s, số suất đã bán, số yêu cầu conflict hợp lệ, duplicate order count, invariant violations, hủy thành công và lượng hoàn kho.

**JVM/app:** CPU% tiến trình, runnable/blocking threads, context switches, Tomcat busy/current/max, Hikari active/idle/pending/acquire/usage, JFR CPU samples/allocations, GC pauses, heap/RSS.

**MySQL:** SQL statements per request, `EXPLAIN ANALYZE`, slow query, lock waits, deadlock count, buffer pool hits, transaction time và rows examined.

**Quan trọng:** HTTP 409 vì hết hàng có thể là **kết quả nghiệp vụ dự kiến**, không phải lỗi hệ thống; ghi số lượng nhưng không biến nó thành “thành công checkout”. HTTP 2xx cũng không đủ chứng minh dữ liệu hợp lệ.

### 7.5. Công bằng và thống kê

- Cùng workload, cùng dataset, cùng cấu hình/CPU quota, cùng độ dài warm-up và đo; không chạy k6 song song với workload khác.
- Cùng một notebook session/host khi khả thi; chạy P1/P2 xen kẽ hoặc ABBA để giảm tác động thứ tự/JIT/cache. Lặp **ít nhất 3 lần** cho bước đánh giá chính, tốt hơn 5+ lần khi có thể; công bố mọi lần.
- So sánh ở **cùng offered load**; dựng đường throughput và latency, thay vì chỉ so RPS peak. Dùng k6 `constant-arrival-rate`/`ramping-arrival-rate` nếu muốn mô hình open; nếu chạy closed model (`stages`) phải giải thích feedback/coordinated omission.
- Ghi CPU của **k6** riêng khi chạy chung host; nếu load generator quá tải, kết luận giới hạn đo và điều chỉnh.
- Tránh thay code + schema + heap + pool + workload cùng lúc: không thể quy tác động cho một thay đổi.
- Với mỗi cải tiến, có `baseline → feature X → (X+Y) → final` và thí nghiệm bật/tắt phù hợp; nếu cuối cùng có nhiều hạng mục thì bổ sung ablation.
- Bảo toàn độ đúng đắn, không chấp nhận RPS cao hơn nếu sai dữ liệu.

**Công thức báo cáo** (ghi rõ đơn vị và định nghĩa):

```text
Throughput improvement (%) = 100 × (RPS_P2 - RPS_P1) / RPS_P1
P95 reduction (%)         = 100 × (P95_P1 - P95_P2) / P95_P1
Correctness violations    = số invariant violations (mục tiêu = 0)
Business throughput       = committed valid orders / measurement seconds
```

Nếu `RPS_P1` hoặc `P95_P1` thuộc workload khác hoặc khác commit/hardware thì **không được áp công thức như so sánh chính thức**.

### 7.6. Thư mục artifacts nên tạo

```text
docs/phase2/
  00-handoff.md                  # bản này (copy vào repository)
  baseline-manifest.md
  source-audit.md
  adr/
    ADR-001-concurrency-policy.md
    ADR-002-read-path.md
    ADR-003-runtime-tuning.md
  test-plan.md
  benchmark-methodology.md
  final-report.md
kaggle/phase2/
  scripts/                       # k6, data generator, monitoring, reset
  notebooks/                     # notebook Kaggle chạy lại được
  datasets/README.md
  results/
    p1-reproduced/
    p2-stock-consistency/
    p2-read-optimization/
    p2-final/
```

Mỗi thư mục run: `manifest.json`, `k6-summary.json`, `per-endpoint.csv`, `resource.csv`, `mysql-metrics.csv`, `invariant-check.json`, `test.log`, `plot*.png`, ghi SHA và câu lệnh chạy. Không commit credentials/private key/raw database có thông tin nhạy cảm.

---

## 8. HỢP ĐỒNG API, BACKWARD COMPATIBILITY VÀ ERROR HANDLING

### 8.1. Không phá các chức năng Pha 1

- Giữ 18 use cases, roles và quyền truy cập.
- Giữ định dạng JSON và lỗi `ApiError` trừ khi quyết định được ghi lại.
- Giữ giá tính bằng BigDecimal và snapshot OrderItem.
- Giữ quy tắc DINE_IN/DELIVERY, payment method và trạng thái đơn.
- Giữ việc `DELETE /api/foods/{id}` là soft delete.
- Không tắt BCrypt, giảm mức xác thực, bypass JWT trong benchmark chính thức.
- Không cache câu trả lời cá nhân/đơn/giỏ theo cách gây rò rỉ giữa các user.

### 8.2. Xử lý xung đột cần thống nhất

| Tình huống | Hành vi mong muốn |
|---|---|
| Stock không đủ tại commit | 409 `INSUFFICIENT_STOCK` hoặc lỗi nghiệp vụ tương thích, rollback |
| Tranh chấp update/lock | 409 `CONCURRENT_UPDATE` (hoặc status được chọn có tài liệu), không corruption |
| Checkout cùng giỏ | Chỉ một kết quả commit theo snapshot; request khác conflict/empty hoặc replay response nếu idempotency được chọn |
| Hủy lặp | Không hoàn kho thêm; 409/200 tùy quyết định contract |
| Retry khi không biết server đã commit | Chỉ an toàn tự động nếu đã có idempotency protocol đáng tin |
| Optimistic lock exception | Nếu chọn `@Version`, thêm handler/kiểm thử code lỗi thích hợp |

**Trước khi code:** tạo ADR về chính sách idempotency và conflict. Đừng lẫn “không double checkout” với “mọi request trùng đều phải trả HTTP 200”.

---

## 9. NHỮNG GÌ KHÔNG ĐƯỢC TÍNH LÀ ĐÓNG GÓP PHA 2

Các mục sau **đã có hoặc chưa chứng minh cần thiết**:

- `@Transactional(readOnly=true)` tại nhiều phương thức đọc.
- `spring.jpa.open-in-view: false`.
- API POST/GET/DELETE, Swagger, Docker, JWT RS256, RBAC, ArchUnit.
- Transaction rollback cơ bản của checkout tuần tự.
- BigDecimal, snapshot tên/giá món, soft-delete, seed.
- Tối ưu `CartService.toCartDto()` bằng batch Food IDs (đã có; chỉ cần đo các đường khác).
- “BCrypt đang giữ DB connection suốt quá trình hash” (không được xác nhận ở LoginService hiện tại; transaction đọc nằm ở repository).
- “500 VUs chứng minh CPU bão hòa”, “200 threads/50 connections chắc chắn sai”, “Caffeine chắc chắn x2 đến x5”, “CQRS giảm 40 đến 60% heap”: **không có bằng chứng hiện tại**.
- `@Version`/row locks/atomic update không tự động chứng minh zero deadlock; phải test, xử lý trạng thái và thứ tự lock.

**Cảnh báo kỹ thuật:** schema dùng `stock_quantity` và `status` (`ACTIVE`/`INACTIVE`), không sao chép SQL ví dụ không khớp lược đồ có cột `stock`/`available` vốn không tồn tại. `orders` không có cột `total_amount`: tính từ items.

---

## 10. RỦI RO & QUYẾT ĐỊNH CÒN PHẢI GHI LẠI

| Câu hỏi | Ảnh hưởng | Người code cần làm |
|---|---|---|
| Chọn baseline commit nào? | Công bằng benchmark và công lao P2 | Chốt manifest/ADR, không sửa baseline cũ |
| Retry checkout khi mất response có yêu cầu idempotency không? | Duplicate order | Chốt contract trước P2-04 |
| Khi Admin PUT tồn kho đồng thời checkout, “giá trị mới” có nghĩa gì? | Lost update/overselling | Xác định set absolute hay adjustment transaction |
| Cho phép bao nhiêu thời gian stale ở menu? | Cache architecture | Chỉ hỏi/định nghĩa nếu định thêm cache |
| Làm sao xử lý conflict/deadlock trong server/client? | Latency/correctness | Ghi HTTP code, bounded retry và log |
| Dùng pagination + fetch collection thế nào? | N+1/in-memory pagination | Đo SQL và correctness |
| Tải checkout dùng bao nhiêu tài khoản/giỏ riêng? | Tính hợp lệ của workload | Generator deterministic, reset |
| Thêm index/CHECK có ảnh hưởng dữ liệu cũ không? | Migration failures | Kiểm tra schema/data migration |
| P2 có bắt buộc kiến trúc mới hoàn toàn không? | Rubric giảng viên | Giải thích đổi **transaction/data-access design** là cải tiến kiến trúc, ghi ADR và thực nghiệm; nếu giảng viên yêu cầu thay style lớn, quyết định phạm vi riêng |

---

## 11. PHÂN CÔNG GỢI Ý CHO NHÓM

| Nhánh công việc | Người phụ trách (điền sau) | Đầu ra được review |
|---|---|---|
| Baseline, Kaggle, monitoring | Chưa phân công | P2-00, P2-01, P2-03, P2-10 |
| Concurrency/transaction/DB | Chưa phân công | P2-02, P2-04, P2-05 |
| ORM/query/schema & read path | Chưa phân công | P2-06, P2-07 |
| Docs, tests, QA, API compatibility | Chưa phân công | P2-11, ADR, PR reviews |

**Git workflow:**

1. `main/master` giữ lịch sử; tạo tag đóng băng P1 và branch `phase2` (hoặc feature branches vào `phase2`).
2. Mỗi Pull Request chỉ giải quyết **một giả thuyết hoặc một thay đổi chức năng**, có mã `P2-xx`.
3. Mỗi PR phải có: issue, lý do, thay đổi file, test, ảnh hưởng API/schema, kết quả benchmark liên quan nếu có, rollback plan.
4. Không merge nếu test hồi quy/ArchUnit fail, hoặc thay đổi concurrency không có integration tests.
5. Không lấy kết quả tốt nhất duy nhất để tuyên bố hiệu năng; gắn commit SHA và raw result với từng PR/thí nghiệm.

---

## 12. CHECKLIST BÀN GIAO CHO NGƯỜI CODE

### Giai đoạn 0: Không sửa ứng dụng

- [ ] Checkout đúng SHA nền, tạo tag và diff với commit JAR cũ.
- [ ] Chạy `mvn test`, Docker Compose, smoke tests, xác nhận OpenAPI hoạt động.
- [ ] Chụp schema/dataset/Java/MySQL/k6 versions và build manifest.
- [ ] Chạy P1 B0 và các scenario mới **trước** bất kỳ tối ưu.
- [ ] Viết C01 đến C10, ghi kết quả P1 thực tế.
- [ ] Profiling tối thiểu CPU, Hikari, SQL, threads/GC, MySQL locks.

### Giai đoạn 1: Xử lý correctness

- [ ] Có ADR-001 giải thích lựa chọn locking/atomic/version.
- [ ] Checkout song song không bán vượt tồn kho; conservation được chứng minh.
- [ ] Hủy đồng thời không hoàn kho hai lần; state transitions đúng.
- [ ] Không mất cập nhật giỏ với checkout; conflict behavior có contract.
- [ ] Có thử Admin update stock đồng thời checkout.
- [ ] Có kiểm thử rollback lỗi và retry/duplicate theo phạm vi đã chốt.
- [ ] Mọi integration tests + ArchUnit PASS.

### Giai đoạn 2: Performance theo bằng chứng

- [ ] Có SQL count/page và EXPLAIN từ baseline.
- [ ] Chỉ thay read path/index nếu số liệu cho thấy cần; giữ correctness.
- [ ] Có parameter sweep Hikari/Tomcat nếu nghi vấn pool/thread.
- [ ] Cache nếu thêm: có freshness, invalidation race tests và benchmark.
- [ ] Có run P1 và P2 cùng hardware/workload/data, lặp nhiều lần.
- [ ] Có ablation so sánh đóng góp từng hạng mục.

### Giai đoạn 3: Hoàn thiện hồ sơ Pha 2

- [ ] README mô tả kiến trúc P1, kiến trúc P2, quyết định và lý do.
- [ ] OpenAPI cập nhật nếu có thay đổi HTTP behavior/header.
- [ ] Báo cáo có ít nhất: sơ đồ, hypotheses, experiment setup, metrics, graphs, correctness evidence, before/after, limitations.
- [ ] Các báo cáo không tuyên bố `CPU-bound`, `N+1 confirmed` hoặc `x% faster` khi chưa có số đo hợp lệ.
- [ ] Có lệnh chạy lại và dữ liệu/snapshot tái lập.
- [ ] Code, docs, benchmark gắn đúng SHA/branch/tag, commit rõ ràng.

**Định nghĩa hoàn thành cuối cùng:** Không phải “code xong tính năng”, mà là **có bằng chứng mã nguồn + test correctness + benchmark trước/sau công bằng + tài liệu đủ để người khác chạy lại và bảo vệ lựa chọn kiến trúc**.

---

## 13. TÀI LIỆU NGUỒN ĐÃ KIỂM TRA (LINK CỐ ĐỊNH THEO COMMIT)

> Các link sau cố định ở `510f6415...` để tránh việc `master` thay đổi làm sai dẫn chứng. Đường dẫn và dòng có thể dùng trực tiếp cho code review. Các ghi chú giả thuyết ban đầu chỉ mang tính tham khảo, **không phải** bằng chứng thực nghiệm.

**Tổng quan và triển khai:**

- [README.md: công nghệ, 18 UC, hướng dẫn chạy](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/README.md)
- [pom.xml: dependencies, Java 21/Spring Boot](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/pom.xml)
- [compose.yaml: MySQL + backend](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/compose.yaml)
- [application.yml: OSIV=false, auth/runtime config](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/main/resources/application.yml#L17-L36)
- [Kiến trúc hiện tại và các giới hạn đã thừa nhận](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/docs/architecture-single-restaurant.md#L123-L133)

**Core nghiệp vụ:**

- [OrderService.java: checkout/list/cancel/state transitions](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/main/java/org/example/service/OrderService.java#L29-L135)
- [FoodService.java: reserveStock/releaseStock](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/main/java/org/example/service/FoodService.java#L98-L119)
- [CartService.java: add/update/remove/cart checkout](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/main/java/org/example/service/CartService.java#L25-L105)
- [OrderRepository.java: findPage/count](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/main/java/org/example/repository/OrderRepository.java#L12-L29)
- [FoodRepository.java: active/search](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/main/java/org/example/repository/FoodRepository.java#L8-L24)
- [Order.java: `items` LAZY default; no @Version](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/main/java/org/example/entity/Order.java#L63-L70)
- [Food.java: `stock_quantity` entity; no @Version](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/main/java/org/example/entity/Food.java#L30-L38)
- [OrderDto.java: `order.getItems()`](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/main/java/org/example/dto/OrderDto.java#L14-L24)
- [FoodDto.java: bao gồm stock/price/status](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/main/java/org/example/dto/FoodDto.java#L6-L12)
- [schema.sql: 7 bảng, keys/constraints](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/main/resources/db/schema.sql)
- [database-design.md: giới hạn P1 và seed](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/docs/database-design.md#L96-L120)

**Bảo mật, test và benchmark:**

- [SecurityConfiguration.java: role access](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/main/java/org/example/config/SecurityConfiguration.java#L18-L48)
- [LoginService.java: auth flow](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/main/java/org/example/service/LoginService.java#L20-L37)
- [MySqlAccountRepository.java: transaction đọc credential](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/main/java/org/example/repository/MySqlAccountRepository.java#L49-L57)
- [LoginRateLimiter.java: synchronized take()](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/main/java/org/example/platform/security/LoginRateLimiter.java#L17-L27)
- [GlobalErrors.java: conflict handling](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/main/java/org/example/common/GlobalErrors.java#L50-L70)
- [ArchitectureTest.java: dependency rules](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/test/java/org/example/ArchitectureTest.java)
- [OrderIntegrationTest.java: rollback/stock tests tuần tự](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/src/test/java/org/example/OrderIntegrationTest.java#L66-L119)
- [Kaggle baseline README: JAR SHA và các chỉ số](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/kaggle/results/phase1-baseline/README.md)
- [k6-summary.txt: kết quả máy đo](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/kaggle/results/phase1-baseline/k6-summary.txt)
- [Kaggle notebook: setup và 4 calls/iteration](https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project/blob/510f6415b6af535ceec77213f0b0c7d5082123f7/kaggle/script/byteme_kaggle_benchmark.ipynb)

---

## 14. TÓM TẮT MỘT TRANG ĐỂ NHÓM BÁM VÀO

**Pha 1:** Backend đầy đủ 18 UC, Spring Boot/Java21/MySQL, Layered Monolith, REST/OpenAPI/JWT/RBAC, Docker, tests và Kaggle k6 lịch sử. Đã có transaction checkout/hủy, snapshot giá, BigDecimal, phân trang, readOnly và OSIV=false. **Không cần làm lại.**

**Điểm yếu chính:** (1) giao dịch/stock/cart/order khi concurrent chưa được bảo vệ hoàn chỉnh và đã được tài liệu P1 chỉ rõ; (2) workload lịch sử không có checkout và thuộc commit khác; (3) không có profiling chứng minh root cause latency; (4) nghi vấn N+1 `GET /orders`, SQL search/scaling, dataset seed rất nhỏ.

**Pha 2 bắt buộc:** đóng băng baseline → viết test concurrency P1 → đo profiling + benchmark P1 mới → sửa transaction/stock/cart/order có ADR → test invariant + regression → benchmark trước/sau công bằng → báo cáo evidence/limitations.

**Pha 2 tùy kết quả đo:** tối ưu `GET /orders`, thêm index, runtime tuning, cache/DTO projection. Không bắt buộc Microservices/Redis/Kafka/CQRS lớn.

**Điều kiện code merge:** có rationale, test, dữ liệu so sánh (nếu là performance), contract API/migration rõ, không làm sai nghiệp vụ.

**Tuyệt đối không ghi sai:** “Pha 2 nhanh gấp X lần”, “zero deadlock”, “CPU chắc chắn bão hòa”, “tắt OSIV là cải tiến mới”, “N+1 đã đo được” khi chưa có số liệu thực tế.

> **KẾT LUẬN:** Tên hướng phát triển nên dùng trong báo cáo là **“Gia cố tính nhất quán giao dịch và tối ưu hiệu năng backend đặt món trên tài nguyên CPU cố định bằng thực nghiệm có kiểm soát”**. Đây là mục tiêu kỹ thuật cụ thể, có khả năng code, đo và bảo vệ; phạm vi cho phép bổ sung tối ưu đọc/cache tùy theo profiling thay vì khóa cứng vào công nghệ chưa chứng minh hiệu quả.
