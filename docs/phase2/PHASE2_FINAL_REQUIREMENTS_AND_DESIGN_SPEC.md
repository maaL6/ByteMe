# BYTEME PHA 2: ĐẶC TẢ YÊU CẦU VÀ THIẾT KẾ HỆ THỐNG HOÀN CHỈNH
## Performance- and Concurrency-Improved Layered Monolith

> **Tài liệu kỹ thuật:** Đặc tả yêu cầu & thiết kế kiến trúc Pha 2 (Master Specification, Source of Truth)
> **Dự án:** ByteMe: Restaurant Ordering System Backend
> **Repository:** `Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project`
> **Nhánh Phát Triển:** `TungBeng`
> **Baseline Commit SHA:** `510f6415b6af535ceec77213f0b0c7d5082123f7` (`p1-frozen-for-phase2`)
> **Trạng thái Tài liệu:** `READY_FOR_APPROVAL` (Chờ Chủ dự án phê duyệt các quyết định mở tại Cổng G0)
> **Nguyên Tắc Bắt Buộc:** Đặc tả & thiết kế kiến trúc, **tuyệt đối KHÔNG viết mã nguồn triển khai trong giai đoạn này**.

---

## MỤC LỤC TÀI LIỆU

1. [Tóm Tắt Điều Hành & Nguyên Tắc Cốt Lõi](#1-tóm-tắt-điều-hành--nguyên-tắc-cốt-lõi)
2. [Kiểm Toán Hiện Trạng Pha 1 & Nền Tảng Phải Giữ](#2-kiểm-toán-hiện-trạng-pha-1--nền-tảng-phải-giữ)
3. [Phân Tích Vấn Đề Trọng Yếu & Ma Trận Bằng Chứng Thực Nghiệm](#3-phân-tích-vấn-đề-trọng-yếu--ma-trận-bằng-chứng-thực-nghiệm)
4. [Bất Biến Nghiệp Vụ & State Machine Đơn Hàng](#4-bất-biến-nghiệp-vụ--state-machine-đơn-hàng)
5. [Kiến Trúc Mục Tiêu & Giao Thức Đồng Thời](#5-kiến-trúc-mục-tiêu--giao-thức-đồng-thời)
6. [Đặc Tả Chi Tiết Yêu Cầu Pha 2 (Chuẩn Hóa 22 Mục)](#6-đặc-tả-chi-tiết-yêu-cầu-pha-2-chuẩn-hóa-22-mục)
7. [Hợp Đồng API & Quy Tắc Tương Thích Ngược](#7-hợp-đồng-api--quy-tắc-tương-thích-ngược)
8. [Cơ Sở Dữ Liệu, Migration & Ràng Buộc Toàn Vẹn](#8-cơ-sở-dữ-liệu-migration--ràng-buộc-toàn-vẹn)
9. [Yêu Cầu Phi Chức Năng, Bảo Mật & Quan Sát](#9-yêu-cầu-phi-chức-năng-bảo-mật--quan-sát)
10. [Chiến Lược Kiểm Thử & Ma Trận Nghiệm Thu](#10-chiến-lược-kiểm-thử--ma-trận-nghiệm-thu)
11. [Backlog Triển Khai Cho Lập Trình Viên (IMP-00 đến IMP-15)](#11-backlog-triển-khai-cho-lập-trình-viên-imp-00-đến-imp-15)
12. [Danh Mục Các Quyết Định Kỹ Thuật Còn Mở (OPEN_DECISION)](#12-danh-mục-các-quyết-định-kỹ-thuật-còn-mở-open_decision)
13. [Quản Trị Rủi Ro & Biện Pháp Kiểm Soát](#13-quản-trị-rủi-ro--biện-pháp-kiểm-soát)
14. [Kế Hoạch Đánh Giá & Benchmark Sau Triển Khai](#14-kế-hoạch-đánh-giá--benchmark-sau-triển-khai)
15. [Ma Trận Truy Vết Toàn Diện (Traceability Matrix)](#15-ma-trận-truy-vết-toàn-diện-traceability-matrix)
16. [Checklist Phê Duyệt Cổng G0/G1 & Bàn Giao Triển Khai](#16-checklist-phê-duyệt-cổng-g0g1--bàn-giao-triển-khai)

---

## 1. TÓM TẮT ĐIỀU HÀNH & NGUYÊN TẮC CỐT LÕI

### 1.1. Bối cảnh và Bài toán
ByteMe là hệ thống backend quản lý đặt món cho nhà hàng, vận hành trên nền tảng **Java 21 LTS**, **Spring Boot 3.5.16** và **MySQL 8.4 LTS InnoDB**.
Pha 1 đã hoàn thành đầy đủ 18 REST APIs cốt lõi, cơ chế xác thực JWT RS256 kết hợp phân quyền vai trò (`CUSTOMER`, `EMPLOYEE`, `ADMIN`), cùng bộ kiểm thử cơ sở **90/90 tests PASS** trên MySQL Testcontainers.

Tuy nhiên, các đợt kiểm toán mã nguồn tĩnh và thử nghiệm đồng thời chuyên sâu (P2-02, P2-03) đã chứng minh các khiếm khuyết sống còn trong cơ chế xử lý đồng thời:
1. **Kiểm tra tồn kho trong bộ nhớ (Check-then-Act)** không có khóa bảo vệ hoặc versioning dẫn đến bán vượt tồn kho (Overselling) và mất mát cập nhật (Lost Update).
2. **Deadlock InnoDB (Error 1213)** do chu trình nâng cấp khóa giữa Foreign Key Shared Lock (S-Lock) và Exclusive Update Lock (X-Lock) khi checkout.
3. **Mất cập nhật giỏ hàng** khi khách hàng thao tác tăng số lượng đồng thời.
4. **Tranh chấp trạng thái đơn hàng** giữa Confirm và Cancel do thiếu nguyên tử hóa ở mức CSDL.
5. **Admin PUT cập nhật số lượng tồn kho tuyệt đối** ghi đè làm mất các giao dịch mua hàng đã hoàn tất.
6. **Vấn nạn N+1 Query** trên `GET /api/orders` khuếch đại 1 HTTP request thành 16 đến 22 câu lệnh SQL phụ.

### 1.2. Mục tiêu cốt lõi của Pha 2
- `OBJ-01: Correctness`: Mọi giao dịch commit phải bảo toàn bất biến tồn kho ($stock \ge 0$, không bán vượt tồn), chuyển đổi trạng thái đơn hàng đúng một lần duy nhất, hoàn kho đúng một lần, và không mất cập nhật giỏ hàng.
- `OBJ-02: Controlled Contention`: Xử lý có kiểm soát mọi tranh chấp khóa, deadlock, timeout; chuyển đổi thành phản hồi nghiệp vụ chuẩn xác (HTTP 409 Conflict với cấu trúc `ApiError`), loại trừ các lỗi HTTP 500 Unhandled. Không cam kết zero-deadlock ảo tưởng dưới mọi interleaving ngẫu nhiên.
- `OBJ-03: Contract Compatibility`: Giữ vững 100% URLs, HTTP Methods, DTO structures, RBAC, và snapshot tiền tệ `BigDecimal` của 18 API Pha 1.
- `OBJ-04: Evidence-Based Optimization`: Tối ưu hóa đường đọc dữ liệu (loại bỏ N+1 query, đánh giá composite index) dựa trên query plan (`EXPLAIN ANALYZE`) và dữ liệu thực tế, giảm độ phức tạp SQL về $O(1)$ thay vì $O(N)$.
- `OBJ-05: Quality & Regression Protection`: Bảo vệ nguyên vẹn 90 baseline tests của Pha 1; xây dựng bộ kiểm thử đồng thời mới với assertion tích cực (positive invariants); không sửa đổi forensic probe cũ để ép pass.
- `OBJ-06: Developer Handoff`: Cung cấp bản đặc tả chi tiết, rõ ràng từng file bị tác động, từng edge case, và từng tiêu chí nghiệm thu để đội ngũ kỹ sư triển khai độc lập mà không bị mơ hồ.

### 1.3. Giới Hạn Phạm Vi Tuyệt Đối (Out of Scope)
- **KHÔNG** phân rã Microservices; giữ vững kiến trúc **Layered Monolith**.
- **KHÔNG** đưa vào Message Broker phân tán (Apache Kafka, RabbitMQ).
- **KHÔNG** đưa vào Distributed Cache phân tán (Redis).
- **KHÔNG** áp dụng Event Sourcing hoặc Full CQRS.
- **KHÔNG** hạ thấp chi phí băm mật khẩu BCrypt cost factor 10 để làm đẹp chỉ số benchmark.
- **KHÔNG** tích hợp cổng thanh toán thực tế hoặc xây dựng giao diện người dùng (Frontend).

### 1.4. Quy Trình Cổng Kiểm Soát (Stage Gates)

```
[G0: Chốt Tài Liệu & Quyết Định Mở] ──► [G1: Duyệt Thiết Kế & Giao Thức Khóa]
                                                     │
                                                     ▼
[G3: Benchmark Đối Chứng Trên Kaggle] ◄── [G2: Hoàn Tất Mã & 100% Tests PASS]
```

| Cổng (Gate) | Điều Kiện Vượt Qua | Người Phê Duyệt | Giới Hạn Nghiêm Ngặt |
| :--- | :--- | :--- | :--- |
| **G0: Chốt Tài Liệu** | Toàn bộ các quyết định mở (`OD-01` đến `OD-06`) được giải đáp và phê duyệt; Backlog chốt. | Chủ dự án & Tech Lead | Chưa được sửa code `src/main/` |
| **G1: Duyệt Thiết Kế** | Giao thức đồng thời cho `Food`, `Cart`, `Order` được thông qua; DDL migration sẵn sàng. | Tech Lead & Reviewer | Chưa sửa code đại trà |
| **G2: Nghiệm Thu Code** | 90 tests baseline PASS + bộ Concurrency Tests mới PASS; migration chạy thành công trên DB test. | QA & Kỹ sư triển khai | Chưa công bố kết quả benchmark |
| **G3: Benchmark Cuối** | Chạy benchmark Pha 1 và Pha 2 trên cùng điều kiện phần cứng Kaggle CPU; báo cáo Ablation Study. | Kỹ sư Benchmark | Không lấy số liệu local để so sánh với Kaggle |

---

## 2. KIỂM TOÁN HIỆN TRẠNG PHA 1 & NỀN TẢNG PHẢI GIỮ

### 2.1. Kiến Trúc Đang Hoạt Động (`SRC`)
- **Runtime:** Java 21, Spring Boot 3.5.16, Spring MVC, Spring Security, Spring Data JPA / Hibernate 6.6, MySQL 8.4 LTS InnoDB.
- **Mô hình kiến trúc:** **Layered Monolith** thuần túy:
  $$\text{Client / k6} \longrightarrow \text{Security Filter} \longrightarrow \text{Controllers} \longrightarrow \text{Services (@Transactional)} \longrightarrow \text{Repositories} \longrightarrow \text{MySQL 8.4}$$
- **Bảo mật & Phân quyền:** JWT RS256 (khóa bất đối xứng RSA 2048-bit), BCrypt cost factor 10, phân quyền RBAC dựa trên 3 vai trò: `CUSTOMER`, `EMPLOYEE`, `ADMIN`. Phân tách quyền sở hữu dữ liệu (Customer chỉ xem/thao tác đơn và giỏ của chính mình).
- **Mô hình Dữ liệu (7 bảng cốt lõi):** `users`, `categories`, `foods`, `carts`, `cart_items`, `orders`, `order_items`. Toàn bộ quan hệ cha-con có ràng buộc khóa ngoại (Foreign Key) và chỉ mục khóa chính/khóa duy nhất (PK/UNIQUE).
- **Bảo toàn Snapshot Lịch Sử:** Bảng `orders` không lưu cột tổng tiền cố định (tổng tiền được tính động từ snapshot `order_items`). Bảng `order_items` lưu trữ bất biến các trường `food_name`, `unit_price`, `quantity` tại thời điểm checkout, hoàn toàn độc lập với các lần cập nhật tên hoặc giá món sau đó của Admin.
- **Nguồn Dữ Liệu Cho Checkout:** Giá tiền và danh sách món ăn khi tạo đơn **bắt buộc đọc từ giỏ hàng hiện tại trong CSDL**, không nhận giá hay danh sách món tùy ý do client tự khai báo trong request payload.
- **Cấu hình JPA hiện tại:** `spring.jpa.open-in-view: false` đã được kích hoạt; toàn bộ logic truy vấn nằm trọn vẹn trong ranh giới `@Transactional` của Service.

### 2.2. Danh Mục 18 REST APIs Hoàn Chỉnh (`SRC`)

| Mã UC | HTTP Method & URI | Phân Quyền | Mục Đích Nghiệp Vụ | Quy Tắc Phải Bảo Toàn Tuyệt Đối |
| :---: | :--- | :---: | :--- | :--- |
| **UC01** | `POST /api/auth/register` | Public | Đăng ký tài khoản khách hàng | Kiểm tra định dạng & tính duy nhất của email, phone. |
| **UC02** | `POST /api/auth/token` | Public | Xác thực đăng nhập, cấp phát JWT | Thuật toán BCrypt cost 10, ký số RS256, rate limit hiện hữu. |
| **UC03** | `GET /api/foods` | Public | Xem danh mục thực đơn | Chỉ hiển thị món `ACTIVE`, lọc theo `categoryId`, giữ nguyên sắp xếp. |
| **UC04** | `GET /api/foods/{id}` | Public | Xem chi tiết một món ăn | Trả về HTTP 404 NOT_FOUND nếu món không tồn tại hoặc `INACTIVE`. |
| **UC05** | `GET /api/foods/search` | Public | Tìm kiếm món ăn theo từ khóa | Tìm kiếm chuỗi ký tự, escape ký tự đặc biệt (`%`, `_`, `!`), lọc category. |
| **UC06** | `POST /api/foods` | `ADMIN` | Tạo món ăn mới vào thực đơn | Kiểm tra trùng tên món; yêu cầu categoryId hợp lệ. |
| **UC07** | `PUT /api/foods/{id}` | `ADMIN` | Cập nhật thông tin món & tồn kho | Cần bổ sung precondition kiểm soát phiên bản (OD-02). |
| **UC08** | `DELETE /api/foods/{id}` | `ADMIN` | Ngừng bán món ăn (Soft-delete) | Chuyển `status = 'INACTIVE'`, không xóa vật lý bản ghi. |
| **UC09** | `GET /api/cart` | `CUSTOMER` | Xem giỏ hàng của khách hiện tại | **Không tạo bản ghi mới trong DB nếu giỏ chưa có (chỉ trả DTO rỗng trong RAM).** |
| **UC10** | `POST /api/cart/items` | `CUSTOMER` | Thêm món ăn vào giỏ | **Cộng dồn số lượng** nếu món đã có trong giỏ; tạo mới nếu chưa có. |
| **UC11** | `PUT /api/cart/items/{id}` | `CUSTOMER` | Đặt lại số lượng món trong giỏ | **Gán giá trị số lượng tuyệt đối**; khác biệt hoàn toàn với phép cộng dồn `POST`. |
| **UC12** | `DELETE /api/cart/items/{id}` | `CUSTOMER` | Xóa món ăn khỏi giỏ hàng | Kiểm tra quyền sở hữu giỏ hàng; không cho xóa giỏ của người khác. |
| **UC13** | `POST /api/orders` | `CUSTOMER` | Đặt hàng từ giỏ hàng hiện tại | Snapshot giỏ $\to$ trừ kho $\to$ snapshot đơn $\to$ xóa giỏ trong 1 transaction. |
| **UC14** | `GET /api/orders/{id}` | `CUSTOMER`/`EMPLOYEE` | Xem chi tiết một đơn hàng | Customer chỉ xem đơn của mình; Employee xem được mọi đơn. |
| **UC15** | `DELETE /api/orders/{id}` | `CUSTOMER` | Khách hàng hủy đơn | **Chỉ được phép hủy khi đơn ở trạng thái `PENDING`.** |
| **UC16** | `POST /api/orders/{id}/confirm` | `EMPLOYEE` | Nhân viên xác nhận đơn hàng | Chuyển trạng thái `PENDING` $\to$ `CONFIRMED`. |
| **UC17** | `PUT /api/orders/{id}/status` | `EMPLOYEE` | Chuyển trạng thái / Hủy đơn | Tuân thủ ma trận chuyển dịch trạng thái hợp lệ theo loại đơn. |
| **UC18** | `GET /api/orders` | `CUSTOMER`/`EMPLOYEE` | Xem danh sách đơn có phân trang | Giữ nguyên bộ lọc (`status`, `type`), phân trang (`page`, `size`), sắp xếp. |

---

## 3. PHÂN TÍCH VẤN ĐỀ TRỌNG YẾU & MA TRẬN BẰNG CHỨNG THỰC NGHIỆM

Bảng dưới đây chuẩn hóa các phát hiện kỹ thuật, phân loại nghiêm ngặt theo mức độ bằng chứng:
- `SRC`: Kiểm tra trực tiếp mã nguồn trong repository.
- `REP`: Kết quả thực nghiệm được ghi nhận trong báo cáo P2-02 / P2-03.
- `INFER`: Suy luận kỹ thuật có cơ sở rõ ràng.

| ID | Vấn Đề Kỹ Thuật & Tác Động | Mức Bằng Chứng | Mức Ưu Tiên | Giải Pháp Pha 2 |
| :---: | :--- | :---: | :---: | :--- |
| **F-01** | **Check-then-act trừ tồn kho:** `FoodService.reserveStock` kiểm tra trong bộ nhớ Java gây oversell / lost update. | `SRC`; C01 Part A `REP`: Tồn 10, nhận 2 đơn mỗi đơn 6. | **P0** | Kiểm tra và trừ kho bằng câu lệnh Atomic Conditional SQL cấp CSDL kèm `version = version + 1`. |
| **F-02** | **InnoDB Deadlock 1213 khi Checkout:** Xung đột giữa Foreign Key S-Lock khi chèn `order_items` và X-Lock khi `UPDATE foods`. | `SRC`; C01 Part B, C07, B6 `REP`: 47.55% lỗi, sập 1 Deadlock 500. | **P0** | Sắp xếp thứ tự khóa tài nguyên cố định `food_id ASC` trước khi thao tác kho; ánh xạ lỗi chuẩn. |
| **F-03** | **Lost Update cập nhật giỏ hàng:** `CartService.addToCart` cộng dồn quantity trên thực thể in-memory gây mất mát cập nhật. | `SRC`; C10 `REP`: 5 lần tăng +1 từ 1 chỉ thành 2 (mất 4 lần). | **P0** | Tuần tự hóa thao tác trên giỏ hàng bằng lock anchor trên dòng `users`. |
| **F-04** | **Tranh chấp hủy đơn & chuyển trạng thái:** Cả 2 luồng cancel cùng trả HTTP 200; Confirm và Cancel chạy đua sinh trạng thái bất nhất. | `SRC`; C03, C04 `REP`: Cả 2 cancel đều nhận 200, tồn kho hoàn bị lost update. | **P0** | Chuyển trạng thái có điều kiện (Conditional Update), giải phóng kho đúng một lần duy nhất. |
| **F-05** | **Admin PUT gán tồn kho tuyệt đối:** Admin cập nhật thông tin món ghi đè số lượng tồn kho tuyệt đối, làm mất số lượng khách vừa mua. | `SRC`; C05 `REP`: Khách mua 5 (còn 15), Admin update 25 $\to$ tồn cuối là 25. | **P0** | Bổ sung precondition kiểm soát phiên bản (Optimistic Locking) hoặc tách biệt API điều chỉnh. |
| **F-06** | **Hai luồng cùng checkout một giỏ hàng:** Tranh chấp xóa giỏ và nạp món phát sinh lỗi `CannotAcquireLockException` (Deadlock). | `SRC`; C02 `REP`: 1 đơn thành công, 1 đơn crash deadlock (không sinh đơn trùng). | **P0** | Khóa giỏ hàng tại điểm bắt đầu checkout qua lock anchor trên `users`; consume 1 lần duy nhất. |
| **F-07** | **Xử lý ngoại lệ đồng thời chưa bao phủ:** `GlobalErrors` chưa bắt `TransactionSystemException` bọc deadlock khi commit, dẫn đến HTTP 500. | `SRC` mã nguồn `GlobalErrors.java`. | **P0** | Kiểm tra nguyên nhân gốc trong `TransactionSystemException` và `ConcurrencyFailureException`, trả về HTTP 409. |
| **F-08** | **Vấn nạn N+1 Query trên danh sách đơn:** Duyệt lazy collection `order.getItems()` trong `OrderDto.fromEntity` sinh 16 đến 22 SQL/request. | `SRC`; B5 `REP`: 712K queries trong 60s; script đo ghi nhận 16 queries/req. | **P1** | Triệt tiêu N+1 bằng Two-Stage Query Fetching hoặc `@BatchSize(size = 50)`; query count $O(1)$. |
| **F-09** | **Full Table Scan khi tìm kiếm:** Truy vấn `LOWER(name) LIKE '%q%'` vô hiệu hóa chỉ mục B-Tree thông thường. | `SRC` mã nguồn `FoodRepository.java`. | **P1 (Điều kiện)** | Đánh giá chỉ mục Composite trên tập dữ liệu mở rộng; giữ nguyên semantics tiếng Việt. |
| **F-10** | **Thiếu ràng buộc CHECK CSDL:** Bảng `foods` thiếu `CHECK (stock_quantity >= 0)`, có thể lưu số âm nếu logic Java lỗi. | `SRC` schema.sql. | **P0/P1** | Bổ sung ràng buộc CHECK cho `foods`, `cart_items`, `order_items` qua DDL migration. |
| **F-11** | **Thiếu cơ chế Schema Migration có phiên bản:** CSDL quản lý bằng `CREATE IF NOT EXISTS`, không tự nâng cấp bảng hiện hữu. | `SRC` schema.sql comment. | **P0** | Thiết lập quy trình migration có phiên bản (Flyway / versioned scripts), kiểm tra preflight. |
| **F-12** | **Retry sau checkout trả về `EMPTY_CART`:** Client bị timeout gửi lại request nhận 400 do giỏ đã bị xóa (chưa phải idempotency). | `SRC`; C09 `REP`: Retry an toàn không sinh đơn trùng, nhưng thiếu Idempotency key. | **P2 (DEFERRED)** | Ghi nhận rõ giới hạn hợp đồng retry; hoãn Idempotency-Key ở Pha 2 (OD-06). |
| **F-13** | **Độ trễ BCrypt bão hòa CPU:** B0 và B3 ghi nhận bão hòa ở 63.5 RPS; 62.28 ms là HTTP latency, không phải pure CPU time. | `SRC`; B0, B3 `REP`. | **P1 (Điều kiện)** | Giữ nguyên BCrypt cost 10; tăng cường Rate Limiting login và điều chỉnh cấu hình k6 thực tế. |
| **F-14** | **Lệch pha Tomcat (200) và HikariCP (50):** 150 servlet threads chênh lệch tiềm ẩn nguy cơ chờ kết nối CSDL (Pool Saturation). | `SRC` application.yml & benchmark. | **P2 (Điều kiện)** | Khảo sát pool waits trước khi tinh chỉnh; không vội vàng thay đổi cấu hình mặc định. |
| **F-15** | **Forensic Probes bị hiểu nhầm là Regression Suite:** `Phase1ConcurrencyProbe` chứa assertions bắt lỗi phải xuất hiện. | `SRC` mã nguồn kiểm thử. | **P0** | Giữ probe làm bằng chứng lịch sử; tạo suite `ConcurrencyCorrectnessTests` riêng cho Pha 2. |

---

## 4. BẤT BIẾN NGHIỆP VỤ & STATE MACHINE ĐƠN HÀNG

### 4.1. Hệ thống 12 bất biến bắt buộc (Business Invariants)

| Mã Bất Biến | Phát Biểu Bất Biến Có Thể Kiểm Chứng | Điểm Kiểm Tra / Phương Pháp Đo |
| :--- | :--- | :--- |
| **`INV-01`** | `foods.stock_quantity >= 0` tại mọi thời điểm sau mọi committed transaction. | Truy vấn CSDL + ràng buộc CHECK MySQL. |
| **`INV-02`** | Tổng số lượng món trong các đơn hàng đã commit thành công không bao giờ vượt quá số lượng hàng thực tế được cung ứng: $\text{Stock}_{\text{final}} = \text{Stock}_{\text{initial}} - \sum \text{Quantity}_{\text{committed}}$. | Đối chiếu dữ liệu (Reconciliation) giữa `order_items` và `foods`. |
| **`INV-03`** | Khi giao dịch checkout thất bại ở bất kỳ bước nào, toàn bộ trạng thái (tồn kho, giỏ hàng, đơn hàng dở dang) phải được rollback nguyên vẹn 100%. | Trạng thái DB trước và sau khi kích hoạt lỗi. |
| **`INV-04`** | Mỗi lần chuyển trạng thái hợp lệ sang `CANCELLED` chỉ được phép kích hoạt hoàn trả tồn kho đúng một lần duy nhất; mọi retry không được hoàn kho lần hai. | Số lượng tồn kho hoàn trả và transition event trong CSDL. |
| **`INV-05`** | Vòng đời đơn hàng tuân thủ ma trận `canMove()` và loại đơn (`DINE_IN` vs `DELIVERY`); các trạng thái `COMPLETED` và `CANCELLED` là trạng thái kết thúc (Terminal), không thể chuyển tiếp. | Ma trận kiểm thử trạng thái đơn hàng. |
| **`INV-06`** | Thao tác `POST /api/cart/items (+q)` đã commit phải cộng đúng số lượng $q$ vào giỏ; thao tác `PUT` phải gán đúng giá trị theo precondition đã công bố. | Kiểm tra dòng `cart_items` sau kiểm thử đồng thời. |
| **`INV-07`** | Hai thao tác sửa giỏ hoặc checkout đồng thời trên cùng tài khoản không được tạo ra snapshot tự mâu thuẫn hoặc làm mất mát cập nhật đã được xác nhận (ACK). | Kiểm tra tính nhất quán giữa cart items và order items. |
| **`INV-08`** | Chỉ chủ sở hữu (`CUSTOMER`) mới có quyền thao tác trên giỏ hàng và đơn hàng của mình; `EMPLOYEE` và `ADMIN` tuân thủ đúng phạm vi phân quyền RBAC. | Kiểm thử bảo mật HTTP 403 Forbidden. |
| **`INV-09`** | Thông tin snapshot của `order_items` (`food_name`, `unit_price`, `quantity`) là bất biến, không bị thay đổi khi Admin sửa tên hoặc giá món ăn sau đó. | So sánh dữ liệu `order_items` trước và sau khi Admin update. |
| **`INV-10`** | Khi xảy ra deadlock, lock timeout hoặc xung đột phiên bản, giao dịch phải được rollback sạch sẽ; phản hồi trả về client đúng cấu trúc hợp đồng; không có partial success. | Kiểm tra nhật ký ngoại lệ và tính toàn vẹn CSDL. |
| **`INV-11`** | Các trường thời gian (`confirmed_at`, `cancelled_at`, `completed_at`) và người thực hiện (`confirmed_by`) phản ánh chính xác lịch sử chuyển dịch trạng thái; không xóa vết xác nhận khi hủy hợp lệ sau khi xác nhận. | Kiểm tra các trường audit trong bảng `orders`. |
| **`INV-12`** | Tập hợp các món ăn trong đơn hàng được tạo phải phản ánh chính xác snapshot của giỏ hàng tại thời điểm checkout có hiệu lực. | Đối chiếu snapshot giỏ hàng và items của đơn hàng mới. |

### 4.2. State Machine Đơn Hàng & Ma Trận Chuyển Dịch Hoàn Chỉnh (`SRC`)

```mermaid
stateDiagram-v2
    [*] --> PENDING: Khách checkout tạo đơn

    PENDING --> CONFIRMED: Employee confirm đơn
    PENDING --> CANCELLED: Customer hoặc Employee hủy đơn

    CONFIRMED --> PROCESSING: Employee bắt đầu chế biến
    CONFIRMED --> CANCELLED: Employee hủy đơn (Customer KHÔNG được hủy)

    PROCESSING --> COMPLETED: DINE_IN (Phục vụ tại bàn xong)
    PROCESSING --> SHIPPING: DELIVERY (Giao hàng cho shipper)
    PROCESSING --> CANCELLED: Employee hủy đơn (Customer KHÔNG được hủy)

    SHIPPING --> COMPLETED: DELIVERY (Khách nhận hàng thành công)

    COMPLETED --> [*]: Trạng thái kết thúc (Terminal)
    CANCELLED --> [*]: Trạng thái kết thúc (Terminal - Hoàn tồn kho 1 lần)
```

### Ma Trận Phân Quyền & Chuyển Trạng Thái Chi Tiết:

| Trạng thái hiện tại | Trạng thái kế tiếp | Tác nhân (Role) | Điều kiện hợp lệ & Quy tắc nghiệp vụ | Hành vi Audit & Tồn kho |
| :--- | :--- | :---: | :--- | :--- |
| `PENDING` | `CONFIRMED` | `EMPLOYEE` | Áp dụng cho cả `DINE_IN` và `DELIVERY`. | Ghi nhận `confirmed_by = actorId`, `confirmed_at = now()`. Tồn kho không đổi. |
| `PENDING` | `CANCELLED` | `CUSTOMER` | Khách tự hủy đơn đang chờ duyệt. | Kích hoạt hoàn tồn kho exactly-once. Ghi nhận `cancelled_at = now()`. |
| `PENDING` | `CANCELLED` | `EMPLOYEE` | Nhân viên từ chối đơn chờ duyệt. | Kích hoạt hoàn tồn kho exactly-once. Ghi nhận `cancelled_at = now()`. |
| `CONFIRMED` | `PROCESSING` | `EMPLOYEE` | Bắt đầu chế biến món tại bếp. | Cập nhật `updated_at = now()`. |
| `CONFIRMED` | `CANCELLED` | **`EMPLOYEE` ONLY** | **Customer bị CẤM hủy (409 Conflict)**. Nhân viên hủy do hết nguyên liệu / sự cố. | Kích hoạt hoàn tồn kho exactly-once. Ghi nhận `cancelled_at = now()`. **GIỮ NGUYÊN `confirmed_by` và `confirmed_at`**. |
| `PROCESSING` | `COMPLETED` | `EMPLOYEE` | **Chỉ áp dụng cho đơn `DINE_IN`**. Khách dùng bữa xong. | Ghi nhận `completed_at = now()`. |
| `PROCESSING` | `SHIPPING` | `EMPLOYEE` | **Chỉ áp dụng cho đơn `DELIVERY`**. Bàn giao shipper. | Cập nhật `updated_at = now()`. |
| `PROCESSING` | `CANCELLED` | **`EMPLOYEE` ONLY** | **Customer bị CẤM hủy**. Nhân viên hủy trong quá trình chế biến. | Kích hoạt hoàn tồn kho exactly-once. Ghi nhận `cancelled_at = now()`. **GIỮ NGUYÊN `confirmed_by` / `confirmed_at`**. |
| `SHIPPING` | `COMPLETED` | `EMPLOYEE` | **Chỉ áp dụng cho đơn `DELIVERY`**. Giao hàng thành công. | Ghi nhận `completed_at = now()`. |
| `SHIPPING` | `CANCELLED` | **BỊ CẤM** | Đơn đang giao không được hủy trực tiếp qua API status. | Trả về HTTP 409 `INVALID_ORDER_TRANSITION`. |
| `COMPLETED` | *Bất kỳ* | **BỊ CẤM** | Trạng thái kết thúc. Bất biến. | Trả về HTTP 409 `INVALID_ORDER_TRANSITION`. |
| `CANCELLED` | *Bất kỳ* | **BỊ CẤM** | Trạng thái kết thúc. Bất biến. | Trả về HTTP 409 `INVALID_ORDER_TRANSITION`. |

---

## 5. KIẾN TRÚC MỤC TIÊU & GIAO THỨC ĐỒNG THỜI

### 5.1. Mô hình kiến trúc Layered Monolith

Hệ thống Pha 2 giữ vững cấu trúc **Layered Monolith**, bổ sung các cơ chế đồng bộ hóa giao dịch và tối ưu hóa truy cập dữ liệu:

```mermaid
flowchart TB
    Client["Client / k6 Load Generator"]

    subgraph Presentation_Layer["Presentation Layer (Spring Web MVC & Security)"]
        SecFilter["JWT Filter (RS256) & Login Rate Limiter"]
        Controllers["Controllers (18 REST APIs)"]
        GlobalErr["GlobalErrors (@RestControllerAdvice)<br/>[Translates Concurrency Exceptions to 409]"]
    end

    subgraph Service_Layer["Service Layer (Business Logic & Transactions)"]
        UserService["UserService"]
        FoodService["FoodService<br/>[Atomic Stock Decrement/Increment]"]
        CartService["CartService<br/>[User-Level Lock Anchor Serialization]"]
        OrderService["OrderService<br/>[Deterministic Lock Ordering food_id ASC]<br/>[Conditional State Transitions]"]
    end

    subgraph Persistence_Layer["Persistence Layer (Spring Data JPA)"]
        FoodRepo["FoodRepository<br/>[Optimistic Version + Modifying Queries]"]
        CartRepo["CartRepository"]
        UserRepo["UserRepository<br/>[Lock Anchor: findByIdForUpdate]"]
        OrderRepo["OrderRepository<br/>[Two-Stage Fetching for N+1 Elimination]"]
    end

    subgraph Database_Layer["Database Layer (MySQL 8.4 LTS InnoDB)"]
        DB[(MySQL 8.4 InnoDB<br/>CHECK Constraints: stock >= 0<br/>Composite Indexes)]
    end

    Client --> SecFilter --> Controllers
    Controllers --> UserService & FoodService & CartService & OrderService
    Controllers -.-> GlobalErr
    UserService & FoodService & CartService & OrderService --> FoodRepo & CartRepo & UserRepo & OrderRepo
    FoodRepo & CartRepo & UserRepo & OrderRepo --> DB
    GlobalErr -.-> |HTTP 409 / 400 Json Error| Client
```

### 5.2. Các nguyên tắc thiết kế bắt buộc (Design Contracts: DC-01 đến DC-09)

- **`DC-01: Single Transaction Boundary`**: Mỗi thao tác checkout phải diễn ra trong **đúng một transaction duy nhất**: đọc giỏ $\to$ trừ kho $\to$ tạo snapshot đơn $\to$ xóa sạch giỏ $\to$ commit. Bất kỳ lỗi nào xảy ra ở giữa phải rollback toàn bộ.
- **`DC-02: Unified Writer Protocol for Food`**: Tất cả các đường ghi tác động vào bảng `foods` (checkout trừ kho, cancel hoàn kho, Admin update thông tin/kho, soft-delete) phải tuân thủ **cùng một giao thức khóa và versioning**. Mọi câu lệnh SQL atomic update phải tăng `version = version + 1` để các luồng JPA Optimistic Locking phát hiện được thay đổi.
- **`DC-03: Protected State Transition Gate`**: Việc chuyển trạng thái đơn hàng và quyền kích hoạt hoàn tồn kho phải được kiểm tra ngay tại điểm ghi CSDL (Atomic Conditional Update với `affectedRows == 1`), không dựa vào trạng thái đọc trước trong JVM memory.
- **`DC-04: Cart Mutation & Checkout Serialization`**: Mọi thao tác ghi giỏ hàng (`add`, `update`, `remove`, `clear`) và checkout của cùng một khách hàng phải tuần tự hóa qua **Lock Anchor trên dòng `users`** (`SELECT id FROM users WHERE id = :userId FOR UPDATE`), giải quyết cuộc đua tạo giỏ đầu tiên và ngăn chặn sửa giỏ khi đang checkout.
- **`DC-05: Deterministic Lock Ordering`**: Trong các giao dịch tác động lên nhiều bản ghi của bảng `foods` (checkout nhiều món, hoàn kho nhiều món), danh sách các món ăn **bắt buộc phải được sắp xếp theo thứ tự `food_id ASC`** trước khi thực hiện bất kỳ thao tác khóa hoặc cập nhật nào. Thứ tự khóa tổng thể toàn hệ thống: `users` (theo `userId`) $\to$ `foods` (theo `food_id ASC`) $\to$ `orders`.
- **`DC-06: Controlled Rollback & Bounded Retry`**: Khi xảy ra xung đột phiên bản hoặc deadlock, giao dịch phải rollback sạch sẽ. Cơ chế thử lại (Retry) chỉ áp dụng cho các thao tác an toàn, có giới hạn số lần và phải mở transaction mới hoàn toàn.
- **`DC-07: Persistence Context Coordination`**: Thận trọng với `@Modifying(clearAutomatically = true)`: thuộc tính này xóa sạch toàn bộ 1st-level cache của EntityManager, có thể làm detached các entity khác đã load trước đó trong cùng transaction. Giải pháp khuyến nghị là: thực hiện các thao tác Atomic SQL trên `Food` trước khi load các entity phụ thuộc, hoặc load metadata qua DTO projections không đưa `Food` vào persistence context.
- **`DC-08: Historical Audit Integrity`**: Các trường thời gian và tác nhân (`confirmed_by`, `confirmed_at`, `cancelled_at`, `completed_at`) phản ánh trung thực lịch sử chuyển dịch trạng thái; không được xóa trường xác nhận khi đơn bị hủy sau đó.
- **`DC-09: Non-Blocking Transaction Scope`**: Không thực hiện các tác vụ chậm, I/O mạng hoặc tính toán băm mật khẩu trong phạm vi transaction CSDL; giải phóng kết nối CSDL càng nhanh càng tốt.

---

## 6. ĐẶC TẢ CHI TIẾT YÊU CẦU PHA 2 (CHUẨN HÓA 22 MỤC)

---

### REQ-P0-01: Đặt trước & bảo toàn tồn kho nguyên tử (Atomic Inventory Reservation)
1. **Requirement ID**: `REQ-P0-01`
2. **Hiện trạng Pha 1**: `FoodService.reserveStock()` đọc thực thể `Food` lên bộ nhớ, kiểm tra `stockQuantity < quantity`, sau đó trừ và gọi `saveAndFlush()`. Không có cơ chế khóa dòng hoặc kiểm tra điều kiện tại CSDL.
3. **Vấn đề thực tế**: Khi nhiều luồng cùng checkout một món ăn, các luồng cùng đọc thấy tồn kho cũ trước khi luồng khác commit, dẫn đến hiện tượng bán vượt số lượng thực tế có sẵn (Overselling) và mất mát cập nhật số dư kho.
4. **Bằng chứng**: Probe C01 Part A ghi nhận 2 luồng cùng đặt 6 món trên tồn kho 10 đều thành công, tồn kho thực tế bị sai lệch còn 4 (thay vì bị từ chối do nhu cầu $12 > 10$).
5. **Mục tiêu**: Đảm bảo tồn kho không bao giờ bị âm, không bán vượt số lượng thực tế, mọi thao tác trừ kho diễn ra nguyên tử tại CSDL và có kiểm soát phiên bản.
6. **Functional Behavior**:
   - Khi checkout, hệ thống thực thi trừ kho bằng câu lệnh Atomic Conditional Update trực tiếp tại CSDL.
   - Nếu số lượng tồn kho khả dụng $\ge$ số lượng yêu cầu và món đang `ACTIVE`, thực hiện trừ kho và tăng `version` thêm 1.
   - Nếu không đủ hàng hoặc món `INACTIVE`, câu lệnh trả về `affectedRows == 0`, hệ thống ném ngay `BusinessException.conflict("INSUFFICIENT_STOCK", ...)`.
7. **Non-Functional Behavior**: Thời gian giữ khóa dòng tại MySQL $\le 5$ms; không làm nghẽn HikariCP pool.
8. **Business Invariants**: `INV-01` ($stock \ge 0$), `INV-02` ($\sum committed \le supply$), `INV-03` (Transaction atomicity).
9. **Affected Components**: `FoodService.java`, `FoodRepository.java`, `Food.java`, `OrderService.java`.
10. **Design Alternatives**:
    - *Phương án A*: Khóa bi quan `SELECT ... FOR UPDATE` theo thứ tự ID tăng dần.
    - *Phương án B*: Atomic Conditional SQL Update (`UPDATE foods SET stock = stock - :qty, version = version + 1 ...`).
    - *Phương án C*: Optimistic Locking thuần túy với retry vòng lặp.
11. **Trade-offs**: Phương án B cho thông lượng cao nhất, giảm tối đa thời gian giữ khóa, nhưng đòi hỏi phải quản lý Persistence Context của JPA để tránh thực thể bị stale.
12. **Recommended Design**: **Phương án B (Atomic Conditional SQL Update) kết hợp tăng `version` đồng bộ**:
    ```sql
    UPDATE foods
    SET stock_quantity = stock_quantity - :quantity,
        version = version + 1,
        updated_at = :now
    WHERE id = :foodId AND stock_quantity >= :quantity AND status = 'ACTIVE';
    ```
    *Lưu ý Persistence Context:* Không lạm dụng `clearAutomatically = true` nếu transaction đã nạp `Cart` hoặc `User`. Tốt nhất là thực hiện trừ kho qua repository method độc lập và load metadata (name, price) cho `OrderItem` qua DTO projection hoặc trước khi update.
13. **API Implications**: Giữ nguyên hợp đồng API; trả về HTTP 409 `INSUFFICIENT_STOCK` khi hết hàng.
14. **Database Implications**: Bổ sung cột `version INT NOT NULL DEFAULT 0` vào bảng `foods`; thêm ràng buộc `CHECK (stock_quantity >= 0)`.
15. **Concurrency Implications**: Kiểm soát chặt chẽ race condition trừ kho; tất cả các writer của `Food` đều cập nhật `version`.
16. **Edge Cases**: Trùng `foodId` trong giỏ hàng; món bị Admin chuyển sang `INACTIVE` ngay trước khi checkout; số lượng đặt bằng đúng tồn kho hiện có (về 0 an toàn).
17. **Tests**: Kiểm thử đa luồng với 50 đến 100 threads cùng tranh chấp 10 món tồn kho; kiểm thử rollback khi món thứ 2 trong đơn bị hết hàng.
18. **Acceptance Criteria**: Đúng 10 suất được bán; 40 đến 90 requests nhận lỗi 409 `INSUFFICIENT_STOCK`; tồn kho cuối cùng = 0; không có đơn hàng dở dang.
19. **Dependencies**: `REQ-P0-06` (Migration DDL), `REQ-P0-05` (Error Handling).
20. **Priority**: **MUST HAVE (P0)**.
21. **Complexity**: **XL**.
22. **Definition of Done**: Mã nguồn tích hợp, kiểm thử Testcontainers vượt qua 100%, không xảy ra bất kỳ trường hợp bán âm kho nào.

---

### REQ-P0-02: Điều phối đồng thời giỏ hàng & xử lý an toàn First-Cart Creation
1. **Requirement ID**: `REQ-P0-02`
2. **Hiện trạng Pha 1**: `CartService.addToCart` đọc giỏ hàng, tìm kiếm món trong collection in-memory, cộng số lượng và gọi `saveAndFlush`. Nếu giỏ chưa có, gọi `cartRepository.save()`.
3. **Vấn đề thực tế**:
   - Khi nhiều luồng cùng bấm tăng số lượng, các luồng cùng đọc số lượng cũ và ghi đè lẫn nhau (Lost Update).
   - Khi người dùng mới chưa có giỏ hàng, 2 request cùng thêm món đầu tiên sẽ tranh chấp chèn vào bảng `carts`, gây vi phạm khóa duy nhất `uq_carts_user` và ném ra lỗi không mong muốn.
4. **Bằng chứng**: Probe C10 ghi nhận 5 lần thêm món (+1) vào giỏ từ số lượng ban đầu là 1 chỉ tạo ra số lượng cuối cùng là 2 (mất 4 lần cập nhật).
5. **Mục tiêu**: Bảo toàn số lượng tích lũy của giỏ hàng; giải quyết tranh chấp tạo giỏ đầu tiên; kiểm soát thứ tự khóa tránh deadlock với checkout.
6. **Functional Behavior**:
   - `POST /api/cart/items (+q)`: Cộng dồn chính xác số lượng $q$.
   - `PUT /api/cart/items/{id} (=q)`: Gán số lượng tuyệt đối $q$.
   - Khi đang checkout, giỏ hàng được khóa để ngăn thao tác sửa đổi xen ngang.
7. **Non-Functional Behavior**: Thao tác giỏ hàng có độ trễ P95 $\le 20$ms; không làm hỏng dữ liệu giỏ.
8. **Business Invariants**: `INV-06` (No Lost Update in Cart), `INV-07` (Single Consumable Cart Generation), `INV-08` (Resource Ownership).
9. **Affected Components**: `CartService.java`, `CartRepository.java`, `UserRepository.java`, `CartItem.java`, `Cart.java`, `OrderService.java`.
10. **Design Alternatives**:
    - *Phương án A*: Khóa dòng cha trên bảng `users` (`SELECT id FROM users WHERE id = :userId FOR UPDATE`) làm mỏ neo tuần tự hóa (Lock Anchor).
    - *Phương án B*: Bắt `DataIntegrityViolationException` khi chèn `carts` và retry trong Java service.
11. **Trade-offs**: Phương án A giải quyết cả trường hợp giỏ chưa có lẫn giỏ đã có, thứ tự khóa đơn giản (`users` $\to$ `foods`), nhưng làm tăng contention trên user row nếu cùng 1 user bắn hàng chục request đồng thời (chờ lock timeout).
12. **Recommended Design**: **Phương án A (Lock Anchor trên `users` table)**:
    - Trong mọi thao tác ghi giỏ hàng (`add`, `update`, `remove`, `clear`) và checkout, thực hiện `userRepository.findByIdForUpdate(userId)` đầu tiên.
    - Sau khi đã giữ khóa user, an toàn kiểm tra `findByUserId` hoặc tạo mới `Cart` mà không lo đụng `uq_carts_user`.
    - Thứ tự khóa toàn cục: `users` $\to$ `foods (ASC)` $\to$ `orders`.
13. **API Implications**: Giữ nguyên hợp đồng 18 API; mã lỗi trả về chuẩn xác.
14. **Database Implications**: Thêm ràng buộc `CHECK (quantity > 0)` trên bảng `cart_items`.
15. **Concurrency Implications**: Tuần tự hóa các thao tác trên giỏ hàng của cùng một người dùng; nếu vượt quá `innodb_lock_wait_timeout` sẽ ném ngoại lệ timeout có kiểm soát (trả về 409).
16. **Edge Cases**: Người dùng chưa có giỏ hàng gửi 10 request thêm món đồng thời; thêm món có số lượng làm tràn số nguyên (`ArithmeticException`); xóa món đang checkout.
17. **Tests**: Kiểm thử 5 đến 10 luồng cùng thêm món lần đầu; kiểm thử 5 luồng cùng tăng số lượng món hiện hữu.
18. **Acceptance Criteria**: 5 luồng cùng thêm +1 từ 1 cho kết quả chính xác bằng 6; tạo giỏ đầu tiên không phát sinh lỗi HTTP 500.
19. **Dependencies**: `REQ-P0-06`.
20. **Priority**: **MUST HAVE (P0)**.
21. **Complexity**: **XL**.
22. **Definition of Done**: Kiểm thử đồng thời tích cực vượt qua 100%, không mất mát số lượng giỏ hàng.

---

### REQ-P0-03: Vòng Đời Đơn Hàng & Hoàn Kho Nguyên Tử Một Lần (Order Lifecycle & Single Refund)
1. **Requirement ID**: `REQ-P0-03`
2. **Hiện trạng Pha 1**: `OrderService.cancel()` kiểm tra `order.getStatus() != PENDING` trong bộ nhớ rồi gán `CANCELLED` và hoàn kho. `OrderService.updateStatus()` cho Employee kiểm tra qua `canMove()`.
3. **Vấn đề thực tế**: Hai request cancel đồng thời cùng vượt qua kiểm tra bộ nhớ và cùng kích hoạt hoàn kho; hoặc Confirm và Cancel chạy đua dẫn đến trạng thái đơn hàng mâu thuẫn.
4. **Bằng chứng**: Probe C03 ghi nhận 2 request cancel cùng trả về HTTP 200 SUCCESS; Probe C04 ghi nhận Employee nhận CONFIRMED trong khi Customer nhận CANCELLED.
5. **Mục tiêu**: Mỗi đơn hàng chỉ được phép chuyển sang trạng thái `CANCELLED` một lần duy nhất; chỉ lần chuyển hợp lệ đầu tiên mới được phép hoàn trả tồn kho; phân định rõ quyền hủy của Customer và Employee; lưu vết kiểm toán chính xác.
6. **Functional Behavior**:
   - Customer chỉ được hủy đơn khi đơn ở trạng thái `PENDING`.
   - Employee được hủy đơn khi đơn ở trạng thái `PENDING`, `CONFIRMED`, hoặc `PROCESSING`.
   - Việc chuyển trạng thái sang `CANCELLED` được thực thi bằng câu lệnh Conditional Update nguyên tử tại CSDL.
   - Chỉ khi câu lệnh trả về `affectedRows == 1` thì mới tiến hành hoàn kho cho các món ăn (theo thứ tự `food_id ASC`).
   - Nếu bất kỳ bước nào thất bại, toàn bộ giao dịch rollback (status không đổi, kho không tăng).
   - Giao dịch đến sau nhận HTTP 409 `INVALID_ORDER_TRANSITION`.
   - Giữ nguyên lịch sử `confirmed_by` và `confirmed_at` nếu đơn bị hủy sau khi đã xác nhận.
7. **Non-Functional Behavior**: Thao tác hủy đơn hoàn tất trong vòng $\le 10$ms; đảm bảo tính toàn vẹn kiểm toán.
8. **Business Invariants**: `INV-04` (Single Cancellation Refund), `INV-05` (Valid Unidirectional State Machine), `INV-11` (Audit Traceability).
9. **Affected Components**: `OrderService.java`, `OrderRepository.java`, `Order.java`, `FoodService.java`.
10. **Design Alternatives**:
    - *Phương án A*: Khóa bi quan `SELECT * FROM orders WHERE id = :id FOR UPDATE`.
    - *Phương án B*: Conditional Status Update trực tiếp tại CSDL với `affectedRows == 1`.
11. **Trade-offs**: Phương án B tránh việc giữ khóa đọc lâu, nhưng cần đảm bảo Persistence Context của Order được đồng bộ chính xác.
12. **Recommended Design**: **Conditional Status Update tại CSDL kết hợp khóa thứ tự kho**:
    ```sql
    UPDATE orders
    SET status = 'CANCELLED', cancelled_at = :now, version = version + 1, updated_at = :now
    WHERE id = :orderId AND status IN (:allowedStatuses) AND version = :expectedVersion;
    ```
    Chỉ khi cập nhật thành công (`affectedRows == 1`) mới lặp danh sách món (theo thứ tự `food_id ASC`) để gọi `foodService.releaseStock()`. Toàn bộ nằm trong `@Transactional`.
13. **API Implications**: Giữ nguyên hợp đồng; trả về HTTP 409 khi chuyển đổi trạng thái không hợp lệ.
14. **Database Implications**: Thêm cột `version INT NOT NULL DEFAULT 0` vào bảng `orders`.
15. **Concurrency Implications**: Ngăn chặn hoàn kho 2 lần và loại bỏ xung đột trạng thái lai tạp.
16. **Edge Cases**: Employee confirm đồng thời với Customer cancel; Employee cancel đơn đang ở trạng thái `PROCESSING`; đơn đã `COMPLETED` bị yêu cầu hủy (bị từ chối).
17. **Tests**: Kiểm thử 2 luồng cùng cancel 1 đơn PENDING; kiểm thử luồng Confirm chạy đua với Cancel; kiểm thử Employee hủy đơn CONFIRMED.
18. **Acceptance Criteria**: Đúng 1 luồng cancel thành công; tồn kho được hoàn trả đúng 1 lần; đơn CONFIRMED bị hủy vẫn lưu giữ `confirmed_by`.
19. **Dependencies**: `REQ-P0-01`, `REQ-P0-06`.
20. **Priority**: **MUST HAVE (P0)**.
21. **Complexity**: **L**.
22. **Definition of Done**: Kiểm thử tích hợp pass 100%, ma trận chuyển đổi trạng thái được bảo vệ trọn vẹn.

---

### REQ-P0-04: Chuẩn hóa hợp đồng cập nhật món & tồn kho của Admin (Admin Stock Mutation Contract)
1. **Requirement ID**: `REQ-P0-04`
2. **Hiện trạng Pha 1**: `PUT /api/foods/{id}` nhận payload `FoodRequest` (chứa `stockQuantity` tuyệt đối) và gán thẳng vào entity `food.setStockQuantity(req.stockQuantity())` mà không có kiểm tra phiên bản dữ liệu trước đó.
3. **Vấn đề thực tế**: Nếu Admin mở trang sửa món từ 10 phút trước (thấy tồn kho 20), trong lúc đó khách mua 5 món (kho còn 15), khi Admin bấm lưu, giá trị 20 sẽ ghi đè lên CSDL làm mất trắng 5 món khách đã mua. Việc chỉ thêm `@Version` không giải quyết được nếu client không gửi version lúc đọc ban đầu.
4. **Bằng chứng**: Probe C05 ghi nhận khách mua 5 món (kỳ vọng còn 15), Admin cập nhật thông tin món đặt kho 25 $\to$ tồn kho cuối cùng là 25, mất hoàn toàn dấu vết 5 món đã bán.
5. **Mục tiêu**: Ngăn chặn việc ghi đè mù quáng làm mất giao dịch mua hàng; thiết lập hợp đồng cập nhật minh bạch có kiểm soát phiên bản và nêu rõ lộ trình chuyển đổi.
6. **Functional Behavior**:
   - Khi Admin gọi `PUT /api/foods/{id}` có chứa trường `stockQuantity`, hệ thống yêu cầu kiểm tra precondition phiên bản dữ liệu.
   - Để bảo vệ stale write đầy đủ, client **bắt buộc phải gửi `expectedVersion`** (hoặc `If-Match` header). Nếu version không khớp $\to$ Trả HTTP 409 `CONCURRENCY_CONFLICT`.
   - Nếu client cũ không gửi `expectedVersion`, hệ thống xem đây là yêu cầu không được bảo vệ đầy đủ: cho phép thực hiện nhưng ghi log cảnh báo kiểm toán audit (hoặc từ chối với 428 Precondition Required theo quyết định chuyển đổi).
   - Nếu không sửa đổi tồn kho (trường `stockQuantity` null trong request), cho phép cập nhật thông tin mô tả, giá bình thường qua optimistic lock.
7. **Non-Functional Behavior**: Bảo vệ tính toàn vẹn số liệu kế toán và kiểm kê kho.
8. **Business Invariants**: `INV-01`, `INV-02`, `INV-09` (Snapshot Immutability).
9. **Affected Components**: `FoodController.java`, `FoodService.java`, `FoodRequest.java`, `Food.java`.
10. **Design Alternatives**:
    - *Phương án A*: Bổ sung trường tùy chọn `expectedVersion` trong `FoodRequest` (chấp nhận rủi ro cho legacy client không gửi).
    - *Phương án B*: Bắt buộc `expectedVersion` khi có `stockQuantity` (breaking change với client không truyền version).
    - *Phương án C*: Tách riêng API điều chỉnh kho `POST /api/foods/{id}/stock-adjustments` (chỉ nhận delta tăng/giảm), bỏ hẳn sửa stock trong PUT.
11. **Trade-offs**: Phương án B bảo vệ đầy đủ nhưng phá vỡ tương thích nếu client không gửi version; Phương án A tương thích ngược nhưng để hở rủi ro cho client cũ.
12. **Recommended Design**: **Phương án A có kiểm soát (Đề xuất xem xét tại `OD-02`)**: Hỗ trợ `expectedVersion: Long` trong `FoodRequest`. Nếu có truyền $\to$ kiểm tra nghiêm ngặt CAS; nếu không truyền $\to$ cho phép kèm warning log audit, đồng thời khuyến nghị client nâng cấp.
13. **API Implications**: Mở rộng `FoodRequest` thêm trường `expectedVersion: Long`.
14. **Database Implications**: Tận dụng cột `version` của bảng `foods`.
15. **Concurrency Implications**: Bảo vệ dữ liệu tồn kho khỏi stale form overwrite khi client tuân thủ hợp đồng.
16. **Edge Cases**: Admin sửa giá món trong khi khách đang checkout món đó (đơn hàng phải snapshot đúng giá tại thời điểm checkout thành công).
17. **Tests**: Kiểm thử Admin update món đồng thời với khách checkout; kiểm thử gửi `expectedVersion` cũ bị từ chối 409.
18. **Acceptance Criteria**: Không bị ghi đè mất tồn kho khi có version; đơn hàng đã checkout giữ nguyên snapshot giá cũ.
19. **Dependencies**: `REQ-P0-01`, `REQ-P0-06`.
20. **Priority**: **MUST HAVE (P0)**.
21. **Complexity**: **L**.
22. **Definition of Done**: Kiểm thử tích hợp xác nhận phát hiện xung đột phiên bản, bảo vệ thành công snapshot dữ liệu.

---

### REQ-P0-05: Chuẩn hóa xử lý ngoại lệ đồng thời & ánh xạ lỗi HTTP 409 (Concurrency Error Handling)
1. **Requirement ID**: `REQ-P0-05`
2. **Hiện trạng Pha 1**: `GlobalErrors.java` đã có handler bắt `PessimisticLockingFailureException` trả về HTTP 409 `CONCURRENT_UPDATE`, nhưng **chưa bắt** `OptimisticLockingFailureException` và **chưa phân loại nguyên nhân gốc** khi commit bị bọc trong `TransactionSystemException`.
3. **Vấn đề thực tế**: Khi phát sinh xung đột `@Version` hoặc deadlock xảy ra lúc transaction commit, Spring Boot ném `TransactionSystemException` ra ngoài, rơi xuống fallback handler và trả về **HTTP 500 INTERNAL_ERROR**.
4. **Bằng chứng**: Kịch bản tải B6 ghi nhận lỗi HTTP 500 khi gặp Deadlock; mã nguồn `GlobalErrors.java` thiếu bóc tách nguyên nhân gốc.
5. **Mục tiêu**: Bóc tách chính xác nguyên nhân gốc của ngoại lệ; chỉ chuyển đổi các lỗi concurrency đã phân loại chắc chắn thành HTTP 409; tuyệt đối không bắt bừa bãi mọi `TransactionSystemException`.
6. **Functional Behavior**:
   - Khi nhận `ConcurrencyFailureException` (hoặc các lớp con `OptimisticLockingFailureException`, `CannotAcquireLockException`, `PessimisticLockingFailureException`) $\to$ Trả về HTTP 409 `CONCURRENCY_CONFLICT` hoặc `CONCURRENT_UPDATE`.
   - Khi nhận `TransactionSystemException`:
     * Sử dụng `NestedExceptionUtils.getMostSpecificCause(e)` để kiểm tra nguyên nhân sâu nhất.
     * NẾU VÀ CHỈ NẾU nguyên nhân gốc là lỗi deadlock MySQL (Error Code 1213, SQLState 40001) hoặc lock wait timeout (Error Code 1205) hoặc `ConcurrencyFailureException` $\to$ Trả về HTTP 409.
     * NẾU nguyên nhân gốc là lỗi khác (lỗi validation pre-commit, lỗi I/O, lỗi logic CSDL) $\to$ Giữ nguyên HTTP 500 `INTERNAL_ERROR` kèm structured error log để không che giấu sự cố hệ thống thật sự.
7. **Non-Functional Behavior**: Không ghi log thông tin nhạy cảm; cấu trúc phản hồi đúng `ApiError`.
8. **Business Invariants**: `INV-10` (Controlled Conflict Response).
9. **Affected Components**: `GlobalErrors.java`.
10. **Design Alternatives**: Bắt toàn bộ `TransactionSystemException` thành 409 (BỊ BÁC BỎ vì che giấu lỗi 500 thật); kiểm tra root cause có chọn lọc (Khuyến nghị).
11. **Trade-offs**: Kiểm tra root cause đòi hỏi duyệt chuỗi exception nhưng đảm bảo tính chính xác phân loại lỗi.
12. **Recommended Design**: Cài đặt bóc tách root cause trong `GlobalErrors.java`:
    ```java
    @ExceptionHandler(TransactionSystemException.class)
    ResponseEntity<ApiError> handleTxException(TransactionSystemException e, HttpServletRequest r) {
        Throwable root = NestedExceptionUtils.getMostSpecificCause(e);
        if (root instanceof SQLException sqlEx && (sqlEx.getErrorCode() == 1213 || sqlEx.getErrorCode() == 1205)) {
            return error(r, 409, "CONCURRENT_UPDATE", "Tranh chấp giao dịch đồng thời, vui lòng thử lại.");
        }
        log.error("Lỗi giao dịch không xử lý được tại {}", r.getRequestURI(), e);
        return error(r, 500, "INTERNAL_ERROR", "Đã xảy ra lỗi hệ thống.");
    }
    ```
13. **API Implications**: Không thay đổi cấu trúc `ApiError(status, code, message, path)`; chuẩn hóa mã code.
14. **Database Implications**: Không tác động schema.
15. **Concurrency Implications**: Chuyển đổi chính xác lỗi deadlock commit thành 409, không che giấu lỗi 500 hệ thống khác.
16. **Edge Cases**: Ngoại lệ lồng nhau 4 đến 5 tầng qua Hibernate, Spring TX, và Hikari.
17. **Tests**: WebMvcTest giả lập ném `OptimisticLockingFailureException` và `TransactionSystemException` bọc SQL Error 1213.
18. **Acceptance Criteria**: 100% các kiểm thử xung đột đồng thời trả về HTTP 409, không có lỗi 500 do deadlock.
19. **Dependencies**: `REQ-P0-01`, `REQ-P0-03`.
20. **Priority**: **MUST HAVE (P0)**.
21. **Complexity**: **M**.
22. **Definition of Done**: Unit test và WebMvc test xác nhận ánh xạ chính xác mọi ngoại lệ đồng thời.

---

### REQ-P0-06: Quản lý schema migration có phiên bản & ràng buộc CHECK toàn vẹn CSDL
1. **Requirement ID**: `REQ-P0-06`
2. **Hiện trạng Pha 1**: CSDL được khởi tạo bằng `schema.sql` với câu lệnh `CREATE TABLE IF NOT EXISTS`. Không có công cụ migration; các bảng hiện hữu không thể tự động nâng cấp; bảng `foods`, `cart_items`, `order_items` thiếu ràng buộc kiểm tra số lượng âm.
3. **Vấn đề thực tế**: Khi thêm cột `version` hoặc ràng buộc mới, ứng dụng triển khai trên CSDL có sẵn sẽ không có các cột này; nếu logic ứng dụng có bug, CSDL chấp nhận lưu số âm.
4. **Bằng chứng**: File `schema.sql` ghi rõ comment: "existing tables are not automatically upgraded"; thiếu các câu lệnh `CHECK`.
5. **Mục tiêu**: Thiết lập cơ chế migration có phiên bản rõ ràng; bổ sung lớp phòng thủ chiều sâu (Defense-in-depth) bằng các ràng buộc `CHECK` cấp CSDL; đảm bảo nâng cấp an toàn từ dữ liệu Pha 1 mà không làm mất mát dữ liệu.
6. **Functional Behavior**:
   - Cung cấp script migration phiên bản V2 nâng cấp từ schema Pha 1.
   - Thêm cột `version INT NOT NULL DEFAULT 0` vào `foods`, `orders`, `cart_items`.
   - Thêm các ràng buộc:
     * `foods.stock_quantity >= 0`
     * `foods.price > 0`
     * `cart_items.quantity > 0`
     * `order_items.quantity > 0`
     * `order_items.unit_price >= 0`
7. **Non-Functional Behavior**: Quá trình migration có tính lũy đẳng (Idempotent) hoặc quản lý phiên bản nghiêm ngặt; có quy trình sao lưu và phục hồi khi gặp lỗi do DDL Implicit Commit của MySQL.
8. **Business Invariants**: `INV-01`, `INV-06`, `INV-09`.
9. **Affected Components**: `resources/db/migration/`, `schema.sql`, cấu hình Spring Boot.
10. **Design Alternatives**:
    - *Phương án A*: Tích hợp Flyway Community Edition.
    - *Phương án B*: Quản lý bằng file SQL đánh số thủ công kèm tài liệu hướng dẫn nâng cấp.
11. **Trade-offs**: Flyway tự động hóa hoàn toàn trên CI/CD, nhưng cần cấu hình baseline cho DB cũ; SQL thủ công giữ dự án gọn nhẹ nhưng phụ thuộc thao tác người.
12. **Recommended Design**: **Phương án Flyway có kiểm soát (Xem xét tại `OD-05`)**:
    - `V1__init_schema.sql`: Snapshot schema Pha 1.
    - `V2__phase2_concurrency_and_constraints.sql`: Bổ sung version, CHECK, index.
    - DB cũ: `baseline-on-migrate: true`, `baseline-version: 1`.
    - DB mới / Testcontainers: chạy V1 $\to$ V2 $\to$ nạp `seed.sql` độc lập.
13. **API Implications**: Không tác động API.
14. **Database Implications**: Thêm 3 cột `version`, 5 ràng buộc `CHECK`, và các chỉ mục composite index.
15. **Concurrency Implications**: MySQL từ chối trực tiếp ở tầng lưu trữ nếu có bất kỳ giao dịch nào cố tình ghi số âm.
16. **Edge Cases**: CSDL Pha 1 đang có sẵn dòng dữ liệu vi phạm (cần script tiền kiểm preflight dọn dẹp trước khi add constraint); lỗi DDL giữa chừng (cần script rollback `U2__...sql`).
17. **Tests**: Kiểm thử chạy migration trên bản sao CSDL Pha 1; kiểm thử chèn trực tiếp `stock_quantity = -1` bị MySQL từ chối.
18. **Acceptance Criteria**: Script migration chạy thành công; các ràng buộc CHECK hoạt động chính xác trên MySQL 8.4; không làm mất dữ liệu cũ.
19. **Dependencies**: Không có.
20. **Priority**: **MUST HAVE (P0)**.
21. **Complexity**: **L**.
22. **Definition of Done**: Migration script được kiểm chứng trên MySQL container; schema checksum được cập nhật.

---

### REQ-P0-07: Triệt tiêu phóng đại truy vấn N+1 trên danh sách đơn hàng `GET /api/orders`
1. **Requirement ID**: `REQ-P0-07`
2. **Hiện trạng Pha 1**: `OrderService.list()` gọi `orders.findPage()` lấy danh sách `Order`, sau đó gọi `OrderDto.fromEntity(order)` duyệt `order.getItems()`. Do quan hệ `@OneToMany(fetch = LAZY)`, Hibernate phát sinh thêm $N$ câu truy vấn `SELECT` phụ vào bảng `order_items`.
3. **Vấn đề thực tế**: Mỗi request đọc 1 trang đơn hàng phát sinh 16 đến 22 câu truy vấn SQL; khi nhiều nhân viên cùng theo dõi danh sách đơn, CSDL bị quá tải truy vấn đọc, gây nghẽn kết nối HikariCP.
4. **Bằng chứng**: Kịch bản B5 ghi nhận 712,352 câu truy vấn SQL trong 60 giây; công cụ đo lường thực tế ghi nhận 16 queries cho 1 request lấy 5 đơn hàng.
5. **Mục tiêu**: **Loại bỏ sự gia tăng tuyến tính của câu lệnh SQL theo kích thước trang $N$ (Độ phức tạp câu lệnh đạt $O(1)$ thay vì $O(N)$)**; bảo toàn 100% pagination, sorting, ownership và DTO structure.
6. **Functional Behavior**:
   - Dữ liệu trả về, cấu trúc phân trang (`page`, `size`, `totalElements`, `totalPages`), bộ lọc và sắp xếp (`createdAt DESC, id DESC`) giữ nguyên 100% tính tương thích ngược với Pha 1.
7. **Non-Functional Behavior**: Giảm $\ge 85\%$ số lượng truy vấn SQL gửi đến MySQL; thời gian phản hồi P95 của `GET /api/orders` $\le 30$ms.
8. **Business Invariants**: `INV-08` (Owner visibility & Role checks), `INV-09` (Data accuracy).
9. **Affected Components**: `OrderRepository.java`, `OrderService.java`, `Order.java`.
10. **Design Alternatives**:
    - *Phương án A (JOIN FETCH trong JPQL phân trang)*: BỊ CẤM vì gây cảnh báo `HHH000104` và in-memory pagination làm nổ RAM.
    - *Phương án B (Two-Stage Query Fetching)*: Truy vấn 1 lấy danh sách ID đơn hàng có phân trang; Truy vấn 2 kéo chi tiết đơn và items bằng `WHERE o.id IN (:ids)`.
    - *Phương án C (Hibernate Batch Fetching)*: Đặt `@BatchSize(size = 50)` trên collection `Order.items`.
11. **Trade-offs**: Phương án B tối ưu nhất về kiểm soát câu lệnh SQL ($O(1)$ tuyệt đối); Phương án C cài đặt đơn giản nhất và đóng vai trò lưới an toàn toàn cục.
12. **Recommended Design**: **Two-Stage Query Fetching kết hợp `@BatchSize(size = 50)` làm lưới an toàn**:
    - Số lượng câu lệnh SQL đo đạc thực tế cố định ở mức **tối đa 3 câu SQL** trong điều kiện đo:
      1. Câu lệnh 1: Phân trang lấy danh sách Order IDs/Entities theo filters: `select o.id from Order o where ... order by o.createdAt desc, o.id desc limit :size offset :offset`.
      2. Câu lệnh 2: Đếm tổng số bản ghi phục vụ metadata phân trang: `select count(o) from Order o where ...`.
      3. Câu lệnh 3: Nạp toàn bộ items của các orders trong trang: `select o from Order o join fetch o.items where o.id in (:ids) order by o.createdAt desc, o.id desc`.
    - Nếu trang rỗng (0 kết quả), số câu lệnh chỉ là 2 (bỏ qua câu lệnh 3).
13. **API Implications**: Giữ nguyên 100% JSON response và query params của `GET /api/orders`.
14. **Database Implications**: Bổ sung chỉ mục `idx_orders_user_status_created` trên bảng `orders` và `idx_order_items_order_id` trên `order_items`.
15. **Concurrency Implications**: Giảm thiểu thời gian chiếm dụng kết nối CSDL trong HikariCP, nâng cao năng lực phục vụ đồng thời của hệ thống.
16. **Edge Cases**: Trang không có đơn hàng nào (0 đơn $\to$ không gọi query nạp items); trang có 1 đơn, 20 đơn; người dùng chỉ xem đơn của mình; nhân viên xem hàng đợi mặc định.
17. **Tests**: Kiểm thử đếm số lượng câu lệnh SQL thực thi bằng Hibernate Statistics hoặc JDBC proxy; kiểm thử tính toàn vẹn dữ liệu phân trang.
18. **Acceptance Criteria**: Số câu lệnh SQL phát sinh không phụ thuộc vào $N$ (cố định $\le 3$ SQL cho 1 trang $\le 100$ đơn); dữ liệu JSON trả về giống hệt Pha 1.
19. **Dependencies**: `REQ-P0-06`.
20. **Priority**: **SHOULD HAVE (P1 - Cốt lõi tối ưu đọc)**.
21. **Complexity**: **L**.
22. **Definition of Done**: Kiểm thử đếm SQL xác nhận loại trừ N+1; kịch bản B5 tăng thông lượng rõ rệt.

---

### REQ-P0-08: Xây dựng bộ kiểm thử concurrency tích cực & bảo vệ regression cơ sở
1. **Requirement ID**: `REQ-P0-08`
2. **Hiện trạng Pha 1**: Có 90 bài test Surefire đang PASS 100%; file `Phase1ConcurrencyProbe.java` là công cụ điều tra chứa các assertion kiểm tra lỗi xuất hiện (nếu hết lỗi thì probe cũ sẽ fail).
3. **Vấn đề thực tế**: Cần một bộ kiểm thử hồi quy tự động chính thức cho Pha 2 để xác minh các bất biến nghiệp vụ được bảo vệ dưới tải đồng thời, đồng thời bảo vệ nguyên vẹn 90 bài test gốc không bị suy thoái.
4. **Bằng chứng**: Báo cáo P2-02 và mã nguồn `Phase1ConcurrencyProbe.java`.
5. **Mục tiêu**: Thiết lập bộ kiểm thử `ConcurrencyCorrectnessTests` với các assertion tích cực khẳng định tính đúng đắn; đảm bảo 90 bài test baseline tiếp tục pass 100%.
6. **Functional Behavior**: Kiểm thử tự động trên Testcontainers MySQL 8.4 thật; sử dụng `ExecutorService`, `CountDownLatch` để kích hoạt xung đột đồng thời chính xác.
7. **Non-Functional Behavior**: Thời gian chạy bộ test chấp nhận được ($\le 2$ phút); độc lập hoàn toàn giữa các ca kiểm thử.
8. **Business Invariants**: Toàn bộ `INV-01` đến `INV-12`.
9. **Affected Components**: `src/test/java/org/example/concurrency/`.
10. **Design Alternatives**: Sửa trực tiếp file probe cũ hoặc giữ nguyên probe cũ và tạo class kiểm thử mới.
11. **Trade-offs**: Giữ nguyên probe cũ giúp lưu trữ bằng chứng lịch sử không thể chối cãi của Pha 1; tạo class mới giúp phân định rạch ròi giữa điều tra và hồi quy.
12. **Recommended Design**: Giữ nguyên `Phase1ConcurrencyProbe.java` (chạy riêng bằng `-Dtest=Phase1ConcurrencyProbe`). Tạo mới `src/test/java/org/example/concurrency/ConcurrencyCorrectnessTests.java` chạy trong build mặc định.
13. **API Implications**: Không tác động API.
14. **Database Implications**: Chạy trên Testcontainers MySQL 8.4 cô lập.
15. **Concurrency Implications**: Cung cấp công cụ đo lường tự động phát hiện lỗi đồng thời cho CI/CD.
16. **Edge Cases**: Thread timeout; deadlock giữa các luồng test; rò rỉ dữ liệu giữa các test cases (giải quyết bằng clean database trước mỗi test).
17. **Tests**: Bao phủ toàn bộ 10 kịch bản tương đương C01 đến C10 nhưng với assertion tính đúng đắn.
18. **Acceptance Criteria**: 90 baseline tests PASS; bộ test concurrency mới PASS 100%.
19. **Dependencies**: `REQ-P0-01` đến `REQ-P0-07`.
20. **Priority**: **MUST HAVE (P0)**.
21. **Complexity**: **L**.
22. **Definition of Done**: Chạy `mvn test` pass toàn bộ các bài kiểm thử cơ sở và đồng thời.

---

### REQ-P1-01: Đánh giá chỉ mục composite & tối ưu hóa truy vấn tìm kiếm món ăn
1. **Requirement ID**: `REQ-P1-01`
2. **Hiện trạng Pha 1**: `FoodRepository.searchActive()` sử dụng `LOWER(name) LIKE '%keyword%' OR LOWER(description) LIKE '%keyword%'`. Dữ liệu seed hiện tại chỉ có 18 món.
3. **Vấn đề thực tế**: Ký tự đại diện ở đầu `%` khiến chỉ mục B-Tree thông thường không thể sử dụng để quét chuỗi; tuy nhiên với tập dữ liệu nhỏ (18 món), Full Table Scan diễn ra dưới 1ms. Cần đánh giá trên tập dữ liệu mở rộng trước khi thay đổi.
4. **Bằng chứng**: Báo cáo P2-03 (kịch bản B2 đạt 1,629 RPS trên dữ liệu mẫu).
5. **Mục tiêu**: Bổ sung chỉ mục Composite Index phục vụ lọc `status` và `category_id`; giữ nguyên ngữ nghĩa tìm kiếm tiếng Việt và ký tự đặc biệt của Pha 1; chỉ nâng cấp Full-Text nếu có bằng chứng thực nghiệm trên dữ liệu lớn.
6. **Functional Behavior**: Giữ nguyên 100% kết quả tìm kiếm chuỗi con tiếng Việt có dấu, ký tự escape (`!`, `%`, `_`).
7. **Non-Functional Behavior**: Không làm suy giảm hiệu năng tìm kiếm; có kết quả `EXPLAIN ANALYZE` minh chứng.
8. **Business Invariants**: Tính đúng đắn của danh mục món ăn hiển thị.
9. **Affected Components**: `FoodRepository.java`, `schema.sql`.
10. **Design Alternatives**:
    - *Phương án A*: Giữ LIKE substring, bổ sung Composite Index `(status, category_id, id)`.
    - *Phương án B*: Thay thế bằng MySQL InnoDB FULLTEXT search với ngram parser.
11. **Trade-offs**: Phương án B thay đổi ngữ nghĩa tìm kiếm (không khớp chuỗi con không trọn từ); Phương án A bảo toàn 100% tính tương thích.
12. **Recommended Design**: **Phương án A (Khuyến nghị)**: Bổ sung Composite Index `idx_foods_status_cat_id` hỗ trợ lọc nhanh danh mục và trạng thái. Giữ nguyên semantics tìm kiếm substring LIKE.
13. **API Implications**: Không đổi API.
14. **Database Implications**: Tạo chỉ mục `CREATE INDEX idx_foods_status_cat_id ON foods (status, category_id, id);`.
15. **Concurrency Implications**: Giảm thiểu I/O đọc trên bảng `foods`.
16. **Edge Cases**: Từ khóa rỗng, từ khóa quá 100 ký tự (bị từ chối bởi validation); từ khóa chứa ký tự đặc biệt `%`, `_`.
17. **Tests**: Kiểm thử tìm kiếm từ khóa tiếng Việt có dấu; kiểm thử phân tích query plan `EXPLAIN`.
18. **Acceptance Criteria**: Kết quả tìm kiếm giống hệt Pha 1; chỉ mục mới được MySQL tận dụng khi lọc category.
19. **Dependencies**: `REQ-P0-06`.
20. **Priority**: **SHOULD HAVE (P1 - Có điều kiện)**.
21. **Complexity**: **M**.
22. **Definition of Done**: Kết quả kiểm thử ngữ nghĩa tìm kiếm đạt 100%, có tài liệu EXPLAIN đối chiếu.

---

### REQ-P1-02: Bảo vệ an toàn luồng xác thực BCrypt & nâng cao năng lực quan sát
1. **Requirement ID**: `REQ-P1-02`
2. **Hiện trạng Pha 1**: Đăng nhập sử dụng BCrypt cost factor 10 thực thi trên Servlet worker thread. Chưa có structured logging cho các sự kiện xung đột đồng thời.
3. **Vấn đề thực tế**: Khi có lượng lớn request đăng nhập dồn dập (như kịch bản B0 lịch sử), CPU bị bão hòa làm nghẽn các request đọc nghiệp vụ khác. Thiếu log có cấu trúc để điều tra nguyên nhân khi có xung đột dữ liệu.
4. **Bằng chứng**: Báo cáo P2-03 (B3 bão hòa ở 63.5 RPS; 25% login trong B0 đẩy P95 lên 8.55s).
5. **Mục tiêu**: Bảo toàn an toàn mật khẩu (giữ nguyên BCrypt cost 10); tăng cường Rate Limiting; bổ sung log có cấu trúc (Correlation ID, entity ID an toàn) khi phát sinh xung đột đồng thời; không lộ dữ liệu nhạy cảm.
6. **Functional Behavior**:
   - Giữ nguyên cơ chế xác thực JWT RS256 và BCrypt cost 10.
   - Khi phát sinh xung đột phiên bản hoặc deadlock, ghi structured log WARN gồm: `timestamp`, `correlationId`, `userId`, `entityType`, `entityId`, `exceptionType`.
   - Tuyệt đối không log mật khẩu thô, private key, hoặc token JWT.
7. **Non-Functional Behavior**: Rate limit ngăn chặn tấn công từ chối dịch vụ (DoS) vào endpoint login; năng lực quan sát hệ thống được nâng cao.
8. **Business Invariants**: An toàn bảo mật thông tin và tính riêng tư người dùng.
9. **Affected Components**: `LoginRateLimiter.java`, `GlobalErrors.java`, cấu hình logging.
10. **Design Alternatives**: Giảm cost factor xuống 8 (BỊ CẤM do vi phạm bảo mật); tách Auth Service (Over-engineering cho đồ án); tăng cường Rate Limiter và tinh chỉnh k6 workload (Khuyến nghị).
11. **Trade-offs**: Giữ cost 10 bảo vệ an toàn tối đa nhưng chấp nhận thông lượng đăng nhập giới hạn bởi năng lực CPU.
12. **Recommended Design**: Duy trì cost 10; tinh chỉnh `LoginRateLimiter` (10 req/phút/IP); bổ sung log định dạng JSON/structured cho các sự kiện xung đột đồng thời; bảo vệ an toàn secret keys.
13. **API Implications**: Không đổi API.
14. **Database Implications**: Không tác động schema.
15. **Concurrency Implications**: Cách ly tác động CPU của luồng login khỏi luồng nghiệp vụ.
16. **Edge Cases**: Quét brute-force mật khẩu; client retry login liên tục khi bị 429 Too Many Requests.
17. **Tests**: Kiểm thử bảo mật xác thực; kiểm thử quét mã độc / secret scan không lọt key vào git.
18. **Acceptance Criteria**: Không lọt secrets; log ghi nhận đầy đủ khi có 409 conflict; rate limit hoạt động đúng.
19. **Dependencies**: `REQ-P0-05`.
20. **Priority**: **SHOULD HAVE (P1)**.
21. **Complexity**: **M**.
22. **Definition of Done**: Kiểm thử bảo mật hoàn tất, cấu hình logging được tích hợp sạch sẽ.

---

### REQ-P2-01: Mô tả giới hạn retry bằng EMPTY_CART & đề xuất Idempotency-Key
1. **Requirement ID**: `REQ-P2-01`
2. **Hiện trạng Pha 1**: Khi checkout thành công, giỏ hàng bị xóa trong cùng transaction. Nếu client bị timeout hoặc mất mạng và gửi lại request `POST /api/orders`, giỏ hàng rỗng khiến service ném `BusinessException.invalid("EMPTY_CART", "Giỏ hàng đang rỗng.")`, trả về HTTP 400.
3. **Vấn đề thực tế (Giới hạn của EMPTY_CART)**:
   - Hành vi này **chưa phải là Idempotency hoàn chỉnh**: Client không nhận lại được `OrderDto` của đơn đã tạo thành công, mà chỉ nhận được thông báo giỏ hàng rỗng. Client không thể biết đơn hàng trước đó đã thành công hay thất bại nếu không gọi thêm `GET /api/orders`.
   - Nếu client kịp nạp thêm món mới vào giỏ hàng trước khi retry, request retry sẽ vô tình đặt một đơn hàng mới thứ hai!
4. **Bằng chứng**: Probe C09 xác nhận retry sau khi checkout nhận `EMPTY_CART`.
5. **Mục tiêu**: Làm rõ giới hạn của giải pháp hiện tại; đề xuất phương án Idempotency Key chính thống cho tương lai nhưng **HOÃN LẠI (DEFERRED)** khỏi phạm vi bắt buộc của Pha 2.
6. **Functional Behavior Hiện Tại**: Duy trì hành vi Pha 1: retry sau khi giỏ đã xóa trả về HTTP 400 `EMPTY_CART` (ngăn chặn duplicate order tức thời nếu giỏ chưa nạp lại). Tài liệu hóa rõ ràng trong OpenAPI.
7. **Non-Functional Behavior**: Không làm tăng độ phức tạp CSDL trong Pha 2.
8. **Business Invariants**: `INV-03` (Singularity of Order Creation), `INV-10`.
9. **Affected Components**: `OrderController.java`, `OrderService.java`, OpenAPI doc.
10. **Design Alternatives**:
    - *Phương án A (Hiện tại)*: Chấp nhận phản hồi `EMPTY_CART` và ghi rõ trong tài liệu API.
    - *Phương án B*: Xây dựng bảng `idempotency_records` lưu kết quả trong cùng transaction và trả lại kết quả cũ khi trùng key.
11. **Trade-offs**: Phương án B là chuẩn công nghiệp nhưng tăng phạm vi và thời gian triển khai; Phương án A đủ an toàn cho đồ án nếu được tài liệu hóa minh bạch.
12. **Recommended Design**: **Xem xét tại `OD-06` (Khuyến nghị HOÃN LẠI - DEFERRED)**. Giữ hành vi hiện tại, bổ sung mô tả rõ ràng trong OpenAPI spec về giới hạn của retry khi giỏ rỗng.
13. **API Implications**: Không đổi API Pha 1; cập nhật mô tả OpenAPI.
14. **Database Implications**: Không thêm bảng mới ở Pha 2.
15. **Concurrency Implications**: Client cần chủ động tra cứu lịch sử đơn hàng qua `GET /api/orders` nếu gặp timeout.
16. **Edge Cases**: Client retry sau khi đã thêm món mới vào giỏ (sẽ tạo đơn mới).
17. **Tests**: Kiểm thử retry checkout sau khi xóa giỏ nhận 400 `EMPTY_CART`.
18. **Acceptance Criteria**: Không sinh đơn trùng lặp khi retry với giỏ rỗng; OpenAPI ghi nhận rõ giới hạn.
19. **Dependencies**: Quyết định `OD-06`.
20. **Priority**: **COULD HAVE (P2 - DEFERRED)**.
21. **Complexity**: **M**.
22. **Definition of Done**: Tài liệu OpenAPI ghi rõ giới hạn; kiểm thử probe C09 pass.

---

### REQ-P2-02: Cân Đối Thông Số Kết Nối Runtime Pool (Runtime Pool Sizing)
1. **Requirement ID**: `REQ-P2-02`
2. **Hiện trạng Pha 1**: Cấu hình mặc định Tomcat 200 worker threads, HikariCP tối đa 50 connections.
3. **Vấn đề thực tế**: Sự chênh lệch giữa 200 threads và 50 connections tiềm ẩn nguy cơ nghẽn hàng đợi kết nối nếu có nhiều request đồng thời giữ connection lâu. Tuy nhiên, trên môi trường thực tế, nếu transaction ngắn ($\le 5$ms), 50 connections có thể đáp ứng hàng nghìn RPS. Cần đo lường trước khi thay đổi.
4. **Bằng chứng**: Báo cáo P2-03 chỉ ra nguy cơ lý thuyết nhưng chưa có số liệu đo đạc thực tế về connection acquisition wait time.
5. **Mục tiêu**: Thiết lập cấu hình runtime cân đối, tránh lãng phí bộ nhớ và chi phí chuyển đổi ngữ cảnh CPU (Context Switching Overhead) trên môi trường tài nguyên giới hạn (như Kaggle 4 vCPU).
6. **Functional Behavior**: Không tác động logic nghiệp vụ.
7. **Non-Functional Behavior**: Hệ thống không phát sinh lỗi `ConnectionTimeoutException`; sử dụng hiệu quả tài nguyên CPU và RAM.
8. **Business Invariants**: Vận hành ổn định.
9. **Affected Components**: `application.yml`.
10. **Design Alternatives**: Giữ nguyên mặc định hoặc tinh chỉnh Tomcat xuống 50 đến 100 threads, HikariCP 30 đến 50 connections.
11. **Trade-offs**: Giảm Tomcat threads giúp kiểm soát tải nhưng có thể làm hàng đợi socket HTTP đầy nhanh hơn nếu có request chậm.
12. **Recommended Design**: Kích hoạt giám sát Actuator HikariCP metrics (`hikaricp.connections.pending`, `hikaricp.connections.acquire`). Chỉ tinh chỉnh khi có dữ liệu đo đạc chứng minh tình trạng nghẽn kết nối trong bài benchmark sau triển khai.
13. **API Implications**: Không đổi API.
14. **Database Implications**: Không tác động schema.
15. **Concurrency Implications**: Cân bằng hàng đợi vào CSDL.
16. **Edge Cases**: Tải ghi dồn dập khiến toàn bộ connection bị chiếm dụng.
17. **Tests**: Chạy bài test tải hỗn hợp B7 theo dõi chỉ số pending connections.
18. **Acceptance Criteria**: Không có lỗi timeout kết nối trong suốt quá trình chạy tải.
19. **Dependencies**: `REQ-P0-07`.
20. **Priority**: **COULD HAVE (P2 - Tùy điều kiện)**.
21. **Complexity**: **M**.
22. **Definition of Done**: Có báo cáo phân tích số liệu kết nối CSDL trước và sau khi tinh chỉnh.

---

## 7. HỢP ĐỒNG API & QUY TẮC TƯƠNG THÍCH NGƯỢC

### 7.1. Nguyên tắc bảo toàn hợp đồng
- Giữ nguyên 100% URL path, HTTP method, và các tham số truy vấn của 18 endpoints Pha 1.
- Định dạng phản hồi lỗi tuân thủ nghiêm ngặt cấu trúc `ApiError`:
  ```json
  {
    "status": 409,
    "code": "CONCURRENCY_CONFLICT",
    "message": "Thông điệp lỗi nghiệp vụ rõ ràng, không chứa stacktrace.",
    "path": "/api/orders"
  }
  ```
- Không tự ý thay đổi kiểu dữ liệu các trường hiện hữu; snapshot tiền tệ luôn là `BigDecimal` (định dạng 2 chữ số thập phân).
- Phân trang trên `GET /api/orders` giữ nguyên các trường: `content`, `page`, `size`, `totalElements`.

### 7.2. Ma trận phản hồi lỗi nghiệp vụ chuẩn hóa

| Tình Huống Tranh Chấp / Nghiệp Vụ | Mã Trạng Thái HTTP | Mã Lỗi (`code`) | Thông Điệp Nghiệp Vụ (`message`) |
| :--- | :---: | :--- | :--- |
| Checkout khi món ăn không đủ số lượng tồn | **409 Conflict** | `INSUFFICIENT_STOCK` | Món "[Tên món]" không đủ tồn kho. |
| Checkout món ăn đã ngừng bán (`INACTIVE`) | **409 Conflict** | `FOOD_UNAVAILABLE` | Món "[Tên món]" đã ngừng bán. |
| Checkout khi giỏ hàng đang rỗng | **400 Bad Request** | `EMPTY_CART` | Giỏ hàng đang rỗng. |
| Chuyển trạng thái đơn không hợp lệ | **409 Conflict** | `INVALID_ORDER_TRANSITION` | Không thể chuyển trạng thái đơn hàng. |
| Customer hủy đơn không ở trạng thái `PENDING` | **409 Conflict** | `INVALID_ORDER_TRANSITION` | Không thể chuyển trạng thái đơn hàng. |
| Phát hiện xung đột phiên bản (@Version) | **409 Conflict** | `CONCURRENCY_CONFLICT` | Dữ liệu đang được cập nhật bởi một giao dịch khác. Vui lòng tải lại và thử lại. |
| Tranh chấp khóa InnoDB / Deadlock 1213 | **409 Conflict** | `CONCURRENT_UPDATE` | Dữ liệu đang được cập nhật đồng thời, vui lòng thử lại. |
| Vi phạm khóa duy nhất (Unique constraint) | **409 Conflict** | `CONFLICT` | Dữ liệu trùng hoặc vi phạm ràng buộc. |
| Không tìm thấy tài nguyên (Món, Đơn, Giỏ) | **404 Not Found** | `*_NOT_FOUND` | Không tìm thấy tài nguyên tương ứng. |
| Thao tác trên giỏ/đơn của người khác | **403 Forbidden** | `FORBIDDEN` | Tài nguyên không thuộc quyền sở hữu của bạn. |

---

## 8. CƠ SỞ DỮ LIỆU, MIGRATION & RÀNG BUỘC TOÀN VẸN

### 8.1. Chiến Lược Chuyển Đổi Sang Flyway Migration (Chi Tiết)
- **Tổ chức thư mục migration:** `src/main/resources/db/migration/`
  1. `V1__init_baseline_schema.sql`: Snapshot đầy đủ DDL Pha 1 (tương đương `schema.sql` hiện tại).
  2. `V2__phase2_concurrency_and_constraints.sql`: Toàn bộ các thay đổi của Pha 2 (version columns, CHECK constraints, composite indexes).
- **Ứng xử với CSDL đã tồn tại (Existing Databases):**
  - Cấu hình Flyway: `spring.flyway.baseline-on-migrate: true`, `spring.flyway.baseline-version: 1`.
  - Flyway tự động đánh dấu CSDL hiện tại là V1 mà không chạy lại script V1, sau đó thực thi tiếp script V2.
  - *Preflight data check:* Trước khi chạy V2 trên DB có sẵn, thực hiện script kiểm tra dữ liệu hiện có:
    ```sql
    SELECT count(*) FROM foods WHERE stock_quantity < 0 OR price <= 0;
    SELECT count(*) FROM cart_items WHERE quantity <= 0;
    SELECT count(*) FROM order_items WHERE quantity <= 0 OR unit_price < 0;
    ```
    Nếu có bản ghi vi phạm, phải xử lý làm sạch dữ liệu trước khi chạy migration.
- **Ứng xử với CSDL mới tạo (Fresh Databases):**
  - Flyway tự động chạy tuần tự `V1` $\to$ `V2`.
- **Ứng xử với Dữ liệu Mẫu (Seed Data) & Testcontainers:**
  - Tách bạch hoàn toàn DDL (migration) và DML (seed data). File `seed.sql` không đưa vào chuỗi migration V1/V2.
  - Trong môi trường kiểm thử (Testcontainers), container khởi động, Flyway tự động chạy migration V1 và V2, sau đó ứng dụng nạp `seed.sql` thông qua `@Sql` hoặc `ResourceDatabasePopulator` trước khi chạy test.
- **Kiểm soát Lỗi Migration & Khả Năng Khôi Phục (Recovery):**
  - Trong MySQL, các câu lệnh DDL (`ALTER TABLE`, `CREATE INDEX`) có cơ chế **Implicit Commit** (tự động commit từng câu lệnh, không thể rollback trong một transaction).
  - Nếu migration V2 bị lỗi giữa chừng, CSDL sẽ rơi vào trạng thái thay đổi một phần.
  - *Biện pháp an toàn:*
    1. Bắt buộc sao lưu CSDL bằng `mysqldump` trước khi chạy migration trên bất kỳ môi trường không disposable nào.
    2. Chạy thử nghiệm (dry-run) migration trên disposable MySQL container trước khi áp dụng vào môi trường chính.
    3. Chuẩn bị sẵn script sửa lỗi/rollback thủ công `U2__phase2_rollback.sql` để đưa CSDL về trạng thái sạch nếu cần.

### 8.2. Nội Dung Script Migration V2 Chuẩn Mực

`src/main/resources/db/migration/V2__phase2_concurrency_and_constraints.sql`:

```sql
-- ====================================================================
-- ByteMe Phase 2: Schema Migration Script (V2)
-- ====================================================================

-- 1. Bổ sung cột VERSION phục vụ kiểm soát đồng thời (Optimistic Locking)
ALTER TABLE `foods` ADD COLUMN `version` INT NOT NULL DEFAULT 0 AFTER `status`;
ALTER TABLE `orders` ADD COLUMN `version` INT NOT NULL DEFAULT 0 AFTER `status`;
ALTER TABLE `cart_items` ADD COLUMN `version` INT NOT NULL DEFAULT 0 AFTER `quantity`;

-- 2. Bổ sung Ràng Buộc Toàn Vẹn CSDL (Defense-in-Depth)
ALTER TABLE `foods` ADD CONSTRAINT `chk_foods_stock_quantity` CHECK (`stock_quantity` >= 0);
ALTER TABLE `foods` ADD CONSTRAINT `chk_foods_price` CHECK (`price` > 0.00);
ALTER TABLE `cart_items` ADD CONSTRAINT `chk_cart_items_quantity` CHECK (`quantity` > 0);
ALTER TABLE `order_items` ADD CONSTRAINT `chk_order_items_quantity` CHECK (`quantity` > 0);
ALTER TABLE `order_items` ADD CONSTRAINT `chk_order_items_unit_price` CHECK (`unit_price` >= 0.00);

-- 3. Bổ sung Composite Indexes tối ưu hóa đường đọc dữ liệu
CREATE INDEX `idx_foods_status_cat_id` ON `foods` (`status`, `category_id`, `id`);
CREATE INDEX `idx_orders_user_status_created` ON `orders` (`user_id`, `status`, `created_at` DESC, `id` DESC);
CREATE INDEX `idx_order_items_order_id` ON `order_items` (`order_id`);
```

---

## 9. YÊU CẦU PHI CHỨC NĂNG, BẢO MẬT & QUAN SÁT

### 9.1. Tính đúng đắn & toàn vẹn dữ liệu (`NFR-CORRECTNESS`)
- Dưới mọi mức độ tải đồng thời (50 đến 100 VUs), hệ thống không bao giờ được phép để lọt bất kỳ vi phạm bất biến nghiệp vụ nào (`INV-01` đến `INV-12`).
- Tuyệt đối không chấp nhận mất mát cập nhật ngầm (Silent Lost Update). Mọi xung đột không thể tự động serialize phải được báo lỗi HTTP 409 rõ ràng.

### 9.2. Năng lực phục vụ & độ trễ (`NFR-PERFORMANCE`)
- Độ trễ phân vị P95 của các API đọc danh mục (`GET /api/foods`, `GET /api/foods/search`) duy trì $\le 30$ms trên máy chủ local và $\le 100$ms trên Kaggle CPU.
- Độ trễ phân vị P95 của API checkout (`POST /api/orders`) duy trì $\le 200$ms dưới tải định mức.
- Số lượng câu lệnh SQL trung bình trên một request xem danh sách đơn hàng cố định ở mức $\le 3$ câu lệnh SQL trong điều kiện đo tiêu chuẩn.

### 9.3. Bảo Mật & Kỷ Luật Secrets (`NFR-SECURITY`)
- Giữ nguyên cơ chế bảo mật khóa RSA 2048-bit và BCrypt cost factor 10.
- Tuyệt đối **KHÔNG commit file chứa private key** (`.pem`), thông tin tài khoản mật, hoặc các thư mục ghi chú cục bộ không theo dõi lên git remote. Kích hoạt git hook tiền kiểm commit.

### 9.4. Khả Năng Quan Sát (`NFR-OBSERVABILITY`)
- Ghi structured log định dạng JSON/standard cho mọi sự kiện xung đột đồng thời, deadlock và retry.
- Định danh rõ `correlationId`, `userId`, `orderId` trong log để thuận tiện truy vết sự cố mà không làm lộ dữ liệu cá nhân (PII) hoặc token.

---

## 10. CHIẾN LƯỢC KIỂM THỬ & MA TRẬN NGHIỆM THU

### 10.1. Kim tự tháp kiểm thử Pha 2

```
             / \
            /   \        Benchmark Đối Chứng Kaggle CPU (B0, B1, B6, B7)
           /     \       [Thực hiện sau khi code xong tại G3]
          /───────\
         /         \      Kiểm Thử Concurrency Tích Cực (TC-01 đến TC-18)
        /           \     [MySQL Testcontainers, CountDownLatch, Multithreaded]
       /─────────────\
      /               \    Kiểm Thử Hồi Quy 90 Baseline Tests Pha 1
     /                 \   [Unit, WebMvc, Integration Tests PASS 100%]
    /───────────────────\
   /                     \ Kiểm Thử Đơn Vị & Ràng Buộc Nghiệp Vụ
  ───────────────────────── [Business Rules, Validations, State Transitions]
```

### 10.2. Danh mục 25 ca kiểm thử nghiệm thu (TC-01 đến TC-25)

| Mã Test | Tình Huống Kiểm Thử | Điều Kiện Đầu Vào | Kết Quả Nghiệm Thu Kỳ Vọng | Loại Kiểm Thử |
| :---: | :--- | :--- | :--- | :---: |
| **TC-01** | Trừ kho đồng thời 2 luồng tranh chấp | Món tồn 10, 2 luồng cùng đặt 6 | Tối đa 1 đơn commit thành công (bán 6, còn 4); đơn kia bị từ chối 409; tồn kho không âm. | Concurrency DB |
| **TC-02** | Trừ kho dồn dập 50 luồng | Món tồn 10, 50 luồng mỗi luồng đặt 1 | Đúng 10 luồng thành công, 40 luồng nhận 409; tồn kho cuối cùng = 0; không oversell. | Concurrency DB |
| **TC-03** | Rollback khi món thứ 2 hết hàng | Đơn có Món 1 (còn) và Món 2 (hết) | Giao dịch rollback 100%; Món 1 không bị trừ kho; giỏ hàng giữ nguyên; không sinh đơn rác. | Integration DB |
| **TC-04** | Hai luồng checkout cùng 1 giỏ hàng | Cùng user, 1 giỏ hàng, 2 luồng gọi checkout | Đúng 1 đơn được tạo; luồng còn lại nhận lỗi xác định (409 hoặc 400); không sinh 2 đơn trùng. | Concurrency DB |
| **TC-05** | Hai luồng cùng cancel 1 đơn PENDING | Đơn PENDING, 2 luồng cùng gọi cancel | Đúng 1 luồng chuyển CANCELLED và hoàn kho đúng 1 lần; luồng kia nhận 409. | Concurrency DB |
| **TC-06** | Employee hủy đơn CONFIRMED | Đơn CONFIRMED, Employee gọi cancel | Hợp lệ theo state machine; hoàn kho đúng 1 lần; giữ vết `confirmed_by`. | API + DB |
| **TC-07** | Customer hủy đơn CONFIRMED | Đơn CONFIRMED, Customer gọi cancel | Bị từ chối HTTP 409 `INVALID_ORDER_TRANSITION`; tồn kho không đổi. | API + DB |
| **TC-08** | Confirm chạy đua với Customer cancel | 1 luồng Confirm, 1 luồng Customer cancel | Kết quả tuần tự hóa hợp lệ: nếu confirm commit trước, customer cancel bị từ chối 409. | Concurrency DB |
| **TC-09** | Employee confirm rồi Employee cancel | Đơn PENDING $\to$ CONFIRMED $\to$ CANCELLED | Chuyển dịch hợp lệ; audit log lưu giữ cả `confirmed_by`, `confirmed_at`, và `cancelled_at`. | Integration DB |
| **TC-10** | 5 luồng cùng thêm món vào giỏ | Giỏ có sẵn 1 món (qty=1), 5 luồng thêm +1 | Số lượng cuối cùng bằng đúng 6 (không mất cập nhật). | Concurrency DB |
| **TC-11** | PUT số lượng giỏ hàng cùng POST thêm | 1 luồng PUT gán 10, 1 luồng POST thêm 2 | Tuân thủ thứ tự tuần tự hóa; không mất cập nhật hoặc trả về conflict nếu stale. | Concurrency DB |
| **TC-12** | Race condition tạo giỏ đầu tiên | User mới chưa có giỏ, 5 luồng cùng thêm món | Đúng 1 giỏ được tạo; không lỗi vi phạm Unique Constraint 500; toàn bộ món được nạp. | Concurrency DB |
| **TC-13** | Thêm món trong khi đang checkout | 1 luồng checkout, 1 luồng thêm món | Tuần tự hóa an toàn: món mới thuộc về giỏ của lần đặt sau hoặc checkout thành công đơn cũ. | Concurrency DB |
| **TC-14** | Admin PUT món đồng thời với checkout | Admin sửa thông tin, khách đặt hàng | Không ghi đè mất tồn kho; nếu stale version thì trả về 409. | Concurrency DB |
| **TC-15** | Soft-delete món đồng thời với checkout | Admin chuyển INACTIVE, khách checkout | Nếu INACTIVE commit trước $\to$ checkout từ chối; nếu checkout trước $\to$ đơn giữ snapshot. | Concurrency DB |
| **TC-16** | 2 giỏ hàng chứa món theo thứ tự đảo ngược | Giỏ A (Món 1, Món 2), Giỏ B (Món 2, Món 1) | Không xảy ra Deadlock 1213 nhờ quy tắc sắp xếp khóa `food_id ASC`. | Concurrency DB |
| **TC-17** | Lỗi runtime đột ngột khi tạo đơn | Inject ngoại lệ sau khi trừ kho | Toàn bộ giao dịch rollback; kho được hoàn trả tự động; giỏ hàng giữ nguyên. | Fault Injection |
| **TC-18** | Ánh xạ ngoại lệ đồng thời sang HTTP 409 | Ném `OptimisticLockingFailureException` | Trả về HTTP 409 `CONCURRENCY_CONFLICT` với cấu trúc `ApiError` chuẩn. | WebMvc Unit |
| **TC-19** | Đọc danh sách đơn không N+1 query | Gọi `GET /api/orders?page=0&size=20` | Số lượng câu lệnh SQL cố định $\le 3$; dữ liệu trả về đầy đủ items và total. | SQL Trace DB |
| **TC-20** | Tìm kiếm món ăn tiếng Việt | Tìm từ khóa có dấu, `%`, `_`, `!` | Kết quả chính xác 100% như Pha 1; chỉ mục composite được tận dụng. | Integration DB |
| **TC-21** | Nâng cấp CSDL từ schema Pha 1 lên Pha 2 | Chạy script migration V2 trên DB Pha 1 | Nâng cấp mượt mà; bảo toàn toàn bộ dữ liệu cũ; các cột version và constraint xuất hiện. | Migration DB |
| **TC-22** | Cài đặt mới CSDL Pha 2 từ đầu | Tạo mới DB với schema V2 | Toàn bộ bảng, index và constraint hoạt động trơn tru. | Fresh Install DB |
| **TC-23** | Retry checkout với giỏ rỗng | Gửi lại checkout sau khi đơn đã tạo | Trả về HTTP 400 `EMPTY_CART` (không sinh đơn trùng); OpenAPI mô tả rõ giới hạn. | Integration DB |
| **TC-24** | Hồi quy toàn bộ bộ test cơ sở | Chạy `mvn test` | Toàn bộ **90/90 baseline tests của Pha 1 PASS 100%**. | Regression Suite |
| **TC-25** | Benchmark đối chứng Kaggle CPU | Chạy k6 B0, B1, B6, B7 trên Kaggle | Đo đạc và lập báo cáo cải thiện hiệu năng định lượng sau khi hoàn tất code. | Final Benchmark |

---

## 11. BACKLOG TRIỂN KHAI CHO LẬP TRÌNH VIÊN (IMP-00 ĐẾN IMP-15)

Backlog triển khai được phân rã thành **16 nhiệm vụ độc lập, tuần tự và có thể kiểm chứng định lượng**:

| Mã Task | Tên Nhiệm Vụ Kỹ Thuật | Mô Tả Phạm Vi & File Tác Động | Độ Phức Tạp | Ưu Tiên | Phụ Thuộc | Tiêu Chí Nghiệm Thu |
| :---: | :--- | :--- | :---: | :---: | :---: | :--- |
| **`IMP-00`** | **Phê duyệt Quyết định Mở & Thiết kế ADRs** | Họp chốt các quyết định `OD-01` đến `OD-06`; ban hành ADRs chính thức. | **M** | **MUST (P0)** | Cổng G0 | Có biên bản duyệt và tài liệu ADR. |
| **`IMP-01`** | **Xây dựng Script DDL Migration V2 & Constraints** | Tạo script `V2__phase2_concurrency_and_constraints.sql` bổ sung version, CHECK, indexes; cấu hình Flyway. | **L** | **MUST (P0)** | `IMP-00` | `TC-21`, `TC-22`. |
| **`IMP-02`** | **Xây dựng Bộ Harness Concurrency Tests Mới** | Tạo `ConcurrencyCorrectnessTests.java` với các assertion tích cực độc lập với probe cũ. | **L** | **MUST (P0)** | `IMP-00` | Sẵn sàng harness chạy đa luồng. |
| **`IMP-03`** | **Cài đặt Trừ Kho Nguyên Tử & Quản Lý Persistence** | Triển khai Atomic Conditional Update trong `FoodRepository` / `FoodService`; phối hợp Persistence Context. | **XL** | **MUST (P0)** | `IMP-01`, `02` | `TC-01`, `TC-02`, `TC-03`, `TC-15`. |
| **`IMP-04`** | **Tuần Tự Hóa Giỏ Hàng & Xử Lý First-Cart Race** | Triển khai lock anchor trên `users`; xử lý an toàn tạo giỏ đầu tiên và cộng dồn quantity. | **XL** | **MUST (P0)** | `IMP-01`, `02` | `TC-04`, `TC-10`, `TC-11`, `TC-12`, `TC-13`. |
| **`IMP-05`** | **State Machine Đơn Hàng & Hoàn Kho Một Lần** | Cài đặt Conditional Transition trong `OrderService` / `OrderRepository`; hoàn kho nguyên tử đúng 1 lần; giữ vết `confirmed_by`. | **L** | **MUST (P0)** | `IMP-01`, `02`, `03` | `TC-05`, `TC-06`, `TC-07`, `TC-08`, `TC-09`. |
| **`IMP-06`** | **Chuẩn Hóa Hợp Đồng Cập Nhật Món Của Admin** | Bổ sung kiểm soát phiên bản `expectedVersion` trong `FoodService.updateFood` để ngăn chặn stale overwrite. | **L** | **MUST (P0)** | `IMP-00`, `03` | `TC-14`, `TC-15`. |
| **`IMP-07`** | **Chuẩn Hóa Exception Handling & Ánh Xạ 409** | Cập nhật `GlobalErrors.java` bóc tách root cause, bắt `ConcurrencyFailureException` và lỗi deadlock commit. | **M** | **MUST (P0)** | `IMP-03` đến `06` | `TC-18`. |
| **`IMP-08`** | **Cập Nhật OpenAPI Spec & Tài Liệu API** | Bổ sung mã lỗi 409, trường `expectedVersion`, và mô tả giới hạn retry giỏ rỗng vào `openapi.yaml`. | **M** | **MUST (P0)** | `IMP-06`, `07` | Khớp contract tests. |
| **`IMP-09`** | **Triệt Tiêu N+1 Query Trên Danh Sách Đơn Hàng** | Cài đặt Two-Stage Query Fetching kết hợp `@BatchSize(size = 50)` trong `OrderRepository` / `OrderService`. | **L** | **SHOULD (P1)** | `IMP-02` | `TC-19` (Số SQL $\le 3$, $O(1)$). |
| **`IMP-10`** | **Đánh Giá Chỉ Mục & Khảo Sát Truy Vấn Tìm Kiếm** | Đánh giá Composite Index trên tập dữ liệu mở rộng; đối chiếu query plan qua `EXPLAIN ANALYZE`. | **M** | **SHOULD (P1)** | `IMP-01` | `TC-20`. |
| **`IMP-11`** | **Bảo Mật Xác Thực & Structured Logging** | Tinh chỉnh Rate Limiter login; bổ sung structured logs cho conflict events; quét mã độc/secrets. | **M** | **SHOULD (P1)** | `IMP-07` | Kiểm tra bảo mật và format logs. |
| **`IMP-12`** | **Kiểm Thử Hồi Quy Toàn Hệ Thống & Đóng Gói** | Chạy toàn bộ 90 baseline tests + bộ concurrency tests mới; đóng gói Docker và build `application.jar`. | **M** | **MUST (P0)** | `IMP-03` đến `11` | `TC-24` (90/90 PASS). |
| **`IMP-13`** | **(Tùy chọn) Triển Khai Idempotency Key Cho Checkout** | Tạo bảng `idempotency_records` và bộ lọc xử lý header `Idempotency-Key` (nếu được duyệt tại `OD-06`). | **XL** | **COULD (P2)** | `IMP-00`, `04`, `05` | `TC-23`. |
| **`IMP-14`** | **(Tùy chọn) Khảo Sát & Tinh Chỉnh Runtime Pool** | Khảo sát thông số Tomcat và HikariCP dựa trên Actuator metrics (nếu có bằng chứng nghẽn kết nối). | **M** | **COULD (P2)** | `IMP-09`, `12` | Báo cáo connection pool metrics. |
| **`IMP-15`** | **Benchmark Đối Chứng Pha 1 vs Pha 2 Trên Kaggle CPU** | Thực thi benchmark đối chứng trên cùng điều kiện phần cứng Kaggle; lập báo cáo hiệu năng hoàn công. | **L** | **MUST (Cuối dự án)** | `IMP-12` | `TC-25` (Cổng G3). |

### Sơ Đồ Phụ Thuộc Triển Khai (Dependency Graph)

```mermaid
flowchart TD
    G0[Phê duyệt Cổng G0] --> IMP00[IMP-00: Chốt Quyết định Mở & ADRs]

    IMP00 --> IMP01[IMP-01: DDL Migration V2]
    IMP00 --> IMP02[IMP-02: Harness Concurrency Tests Mới]

    IMP01 --> IMP03[IMP-03: Trừ Kho Nguyên Tử Food]
    IMP02 --> IMP03

    IMP01 --> IMP04[IMP-04: Tuần Tự Hóa Giỏ Hàng]
    IMP02 --> IMP04

    IMP03 --> IMP05[IMP-05: State Machine & Hoàn Kho Đơn]
    IMP03 --> IMP06[IMP-06: Hợp Đồng Admin Sửa Kho]

    IMP04 --> IMP07[IMP-07: Chuẩn Hóa Lỗi 409 GlobalErrors]
    IMP05 --> IMP07
    IMP06 --> IMP07

    IMP06 --> IMP08[IMP-08: Cập Nhật OpenAPI Spec]
    IMP07 --> IMP08

    IMP02 --> IMP09[IMP-09: Triệt Tiêu N+1 Order List]
    IMP01 --> IMP10[IMP-10: Đánh Giá Chỉ Mục Search]
    IMP07 --> IMP11[IMP-11: Bảo Mật & Structured Logging]

    IMP08 --> IMP12[IMP-12: Hồi Quy Toàn Bộ 90 Tests & Đóng Gói]
    IMP09 --> IMP12
    IMP10 --> IMP12
    IMP11 --> IMP12

    IMP12 --> IMP15[IMP-15: Benchmark Đối Chứng Trên Kaggle CPU]

    IMP00 -.-> |Tùy chọn| IMP13[IMP-13: Idempotency Key]
    IMP12 -.-> |Tùy chọn| IMP14[IMP-14: Tinh Chỉnh Runtime Pool]
    IMP13 -.-> IMP12
```

---

## 12. DANH MỤC CÁC QUYẾT ĐỊNH KỸ THUẬT CÒN MỞ (OPEN_DECISION)

> [!IMPORTANT]
> **QUY TẮC PHÊ DUYỆT BẮT BUỘC:**
> Toàn bộ 6 quyết định dưới đây hiện ở trạng thái **`PROPOSED`** hoặc **`DEFERRED`**.
> **Chỉ có Người dùng (Chủ dự án / Tech Lead) mới có thẩm quyền chuyển trạng thái sang `APPROVED`.**
> Tài liệu kỹ thuật tuyệt đối không được tự ý đánh dấu `APPROVED` khi chưa có văn bản phê duyệt chính thức.

---

### `OD-01`: Phối Hợp Giữa Atomic Stock SQL, `@Version`, Hibernate Persistence Context & Các Đường Cập Nhật Tồn Kho
- **Trạng thái:** **`PROPOSED`** (Đề xuất giải pháp, chờ Chủ dự án duyệt)
- **Vấn đề kỹ thuật:**
  1. Khi trừ kho bằng câu lệnh Atomic Conditional SQL:
     ```sql
     UPDATE foods
     SET stock_quantity = stock_quantity - :qty, version = version + 1, updated_at = :now
     WHERE id = :id AND stock_quantity >= :qty AND status = 'ACTIVE';
     ```
     Câu lệnh này thực thi trực tiếp tại CSDL và bỏ qua Persistence Context của JPA.
  2. Nếu dùng `@Modifying(clearAutomatically = true)`, Spring Data JPA sẽ xóa sạch 1st-level cache của EntityManager. Nếu trước đó trong cùng transaction đã nạp các entity khác (như `User`, `Cart`), việc xóa cache sẽ làm detached các entity này, dẫn đến nguy cơ mất uncommitted changes hoặc gây `LazyInitializationException`.
  3. Cần đồng bộ giữa các đường cập nhật: Checkout (trừ kho), Cancellation (hoàn kho), Admin update (sửa kho), và Soft-delete (ngừng bán).
- **Phương án đề xuất (`PROPOSED`):**
  - **Không sử dụng `clearAutomatically = true` một cách tùy tiện.**
  - Thiết kế quy trình checkout: Thực thi câu lệnh Atomic SQL trừ kho độc lập ở đầu bước đặt hàng, lấy metadata của món (giá, tên) thông qua projection query (không nạp thực thể `Food` đầy đủ vào Persistence Context).
  - Tất cả các thao tác ghi trên `Food` đều phải cập nhật `version = version + 1`:
    * Checkout: `stock_quantity = stock_quantity - :qty, version = version + 1`.
    * Cancel: `stock_quantity = stock_quantity + :qty, version = version + 1`.
    * Admin update: Kiểm tra `@Version` qua JPA Hibernate.
    * Soft delete: `status = 'INACTIVE', version = version + 1`.
  - Nhờ việc tăng `version` ở mọi câu lệnh SQL trực tiếp, nếu Admin cố tình update một món ăn vừa bị checkout hoặc hoàn kho, Hibernate sẽ phát hiện version trong DB đã tăng và ném `OptimisticLockingFailureException`.
- **Hệ quả nếu không chốt:** Xảy ra hiện tượng Hibernate dirty flush ghi đè dữ liệu cũ lên CSDL sau khi câu lệnh SQL đã chạy, hoặc Admin vô tình ghi đè số lượng tồn kho.

---

### `OD-02`: Hợp đồng cập nhật tồn kho của Admin (`PUT /api/foods/{id}`) & Version Precondition
- **Trạng thái:** **`PROPOSED`** (Đề xuất giải pháp, chờ Chủ dự án duyệt)
- **Vấn đề kỹ thuật:**
  1. Payload `FoodRequest` hiện tại chứa trường `stockQuantity` tuyệt đối. Admin mở form sửa món từ lâu rồi submit sẽ vô tình ghi đè làm mất các đơn hàng vừa bán trong khoảng thời gian đó.
  2. Nếu mô tả `expectedVersion` là "tùy chọn" thì **KHÔNG THỂ bảo vệ stale write đầy đủ**: Một client cũ không gửi `expectedVersion` thì hệ thống vẫn ghi đè mù quáng.
  3. Nếu bắt buộc gửi `expectedVersion` thì đây là một Breaking Change đối với các client API Pha 1 hiện tại.
- **Phương án đề xuất (`PROPOSED`):**
  - **Phân định rõ 2 cấp độ bảo vệ:**
    * *Cấp độ 1 (Bảo vệ hoàn toàn - Full Protection):* Client gửi kèm trường `expectedVersion: Long` trong payload của `PUT /api/foods/{id}` (hoặc header `If-Match`). Hệ thống kiểm tra: nếu `food.getVersion() != expectedVersion` $\to$ Từ chối với HTTP 409 `CONCURRENCY_CONFLICT`.
    * *Cấp độ 2 (Tương thích ngược có cảnh báo - Transitional Legacy):* Nếu client không gửi `expectedVersion`, hệ thống ghi nhận đây là **Unprotected Legacy Write**: chấp nhận cập nhật nhưng bắt buộc ghi log cảnh báo kiểm toán audit ở mức `WARN [AUDIT_UNPROTECTED_ADMIN_WRITE]`.
  - **Lộ trình chuyển đổi (Transition Plan):**
    - Pha 2: Bổ sung trường `expectedVersion` tùy chọn vào `FoodRequest`, cập nhật OpenAPI spec để thông báo deprecate hành vi ghi đè không có version.
    - Pha kế tiếp: Chuyển `expectedVersion` thành bắt buộc (hoặc tách riêng endpoint chuyên dụng `POST /api/foods/{id}/stock-adjustments` chỉ nhận delta tăng/giảm).
- **Hệ quả nếu không chốt:** Không có căn cứ rõ ràng để phân biệt giữa lỗi tranh chấp đồng thời và hành vi cố tình kiểm kê kho của Admin.

---

### `OD-03`: Đặc tả Lock Anchor trên User cho toàn bộ đường ghi giỏ hàng & checkout
- **Trạng thái:** **`PROPOSED`** (Đề xuất giải pháp, chờ Chủ dự án duyệt)
- **Vấn đề kỹ thuật:**
  1. `GET /api/cart` không tạo dòng mới trong `carts`. Khi một người dùng mới chưa có giỏ hàng gửi 2 request `POST /api/cart/items` đồng thời, cả 2 luồng cùng thấy chưa có giỏ và cùng gọi `INSERT INTO carts (user_id)`, dẫn đến lỗi đụng khóa duy nhất `uq_carts_user`.
  2. Nếu chỉ khóa trên bảng `carts`, một dòng chưa tồn tại thì không thể bị khóa bằng `SELECT ... FOR UPDATE`.
- **Phương án đề xuất (`PROPOSED`):**
  - **Cơ chế Lock Anchor:** Sử dụng chính dòng người dùng trong bảng `users` (`userRepository.findByIdForUpdate(userId)`) làm điểm neo tuần tự hóa cho **toàn bộ các đường ghi**:
    * `POST /api/cart/items` (thêm món / cộng dồn)
    * `PUT /api/cart/items/{id}` (đặt lại số lượng)
    * `DELETE /api/cart/items/{id}` (xóa món)
    * `POST /api/orders` (checkout và xóa giỏ)
  - **Thứ tự khóa toàn cục (Global Lock Hierarchy):**
    $$\text{users (theo userId)} \longrightarrow \text{foods (sắp xếp strictly theo food\_id ASC)} \longrightarrow \text{orders / order\_items}$$
  - **Kiểm soát Timeout & Deadlock (Bỏ mọi tuyên bố an toàn tuyệt đối):**
    * Việc tuần tự hóa trên user row giúp giải quyết triệt để cuộc đua tạo giỏ đầu tiên và tranh chấp giỏ hàng của cùng một người dùng.
    * Tuy nhiên, nếu nhiều request của cùng user dồn dập, các luồng sau sẽ xếp hàng chờ. Nếu thời gian chờ vượt quá `innodb_lock_wait_timeout` (mặc định 50s, nên cấu hình 5 đến 10s cho web), MySQL sẽ ném ngoại lệ `LockTimeoutException` / `CannotAcquireLockException`.
    * Hệ thống không tuyên bố "loại bỏ hoàn toàn mọi deadlock" mà cam kết: **Bảo đảm thứ tự khóa nhất quán để triệt tiêu deadlock chu trình đã biết (C07), và bắt ngoại lệ timeout/deadlock chuyển đổi thành HTTP 409 có kiểm soát.**
- **Hệ quả nếu không chốt:** Hai request thêm món đầu tiên của user mới sẽ gây sập lỗi HTTP 500 vi phạm Unique Constraint.

---

### `OD-04`: Ma Trận Chuyển Trạng Thái Đơn Hàng & Hoàn Kho Đúng Một Lần (Exactly-Once Refund)
- **Trạng thái:** **`PROPOSED`** (Đề xuất giải pháp, chờ Chủ dự án duyệt)
- **Vấn đề kỹ thuật:**
  1. Phải phân định rạch ròi quyền hạn giữa Customer và Employee để không phá vỡ state machine hiện hữu của Pha 1.
  2. Đảm bảo tồn kho chỉ được hoàn trả đúng một lần duy nhất, kể cả khi có 2 request cancel gửi đến đồng thời hoặc request retry gửi lại nhiều lần.
  3. Lưu giữ chính xác các trường lịch sử audit (`confirmed_by`, `confirmed_at`, `cancelled_at`).
- **Phương án đề xuất (`PROPOSED`):**
  - **Quy tắc phân quyền:**
    * Customer: Chỉ được phép hủy đơn ở trạng thái `PENDING`.
    * Employee: Được phép hủy đơn ở các trạng thái `PENDING`, `CONFIRMED`, và `PROCESSING`. Tuyệt đối không được hủy đơn `SHIPPING` hoặc `COMPLETED`.
  - **Cơ chế Exactly-Once Stock Restoration:**
    * Thao tác chuyển trạng thái đơn hàng sang `CANCELLED` phải được thực thi bằng câu lệnh Atomic Conditional Update tại CSDL:
      ```sql
      UPDATE orders
      SET status = 'CANCELLED', cancelled_at = :now, version = version + 1, updated_at = :now
      WHERE id = :orderId AND status IN (:allowedStatuses) AND version = :expectedVersion;
      ```
    * Quyền hoàn kho được gắn chặt với số dòng bị ảnh hưởng (`affectedRows`):
      - NẾU `affectedRows == 1`: Luồng này giành được quyền hủy đơn. Thực thi hoàn trả tồn kho cho từng món trong đơn (theo thứ tự `food_id ASC`).
      - NẾU `affectedRows == 0`: Đơn hàng đã bị hủy hoặc chuyển trạng thái bởi luồng khác. Luồng này KHÔNG ĐƯỢC HOÀN KHO; ném ngay `BusinessException.conflict("INVALID_ORDER_TRANSITION")`.
  - **Tính toàn vẹn Audit & Rollback:**
    * Nếu đơn đã CONFIRMED rồi sau đó bị Employee hủy: trường `confirmed_by` và `confirmed_at` được **giữ nguyên vẹn làm bằng chứng lịch sử**, trường `cancelled_at` được ghi nhận thêm.
    * Toàn bộ phương thức hủy đơn nằm trong ranh giới `@Transactional`. Nếu bước hoàn kho cho bất kỳ món nào gặp sự cố (ví dụ lỗi DB), toàn bộ giao dịch rollback: trạng thái đơn không bị đổi sang `CANCELLED` và các món đã hoàn trước đó được khôi phục.
- **Hệ quả nếu không chốt:** Tồn kho bị hoàn nhiều lần hoặc Customer bị mất quyền hủy hợp lệ trong khi Employee bị hạn chế sai quy trình.

---

### `OD-05`: Chiến lược chuyển đổi sang Flyway Migration cho toàn bộ môi trường
- **Trạng thái:** **`PROPOSED`** (Đề xuất giải pháp, chờ Chủ dự án duyệt)
- **Vấn đề kỹ thuật:**
  1. Hiện tại CSDL sử dụng `schema.sql` với `CREATE TABLE IF NOT EXISTS`, không có khả năng tự động thêm cột `version` hay ràng buộc `CHECK` cho database đã có dữ liệu.
  2. Cần chiến lược migration đồng bộ cho 3 môi trường: CSDL đã tồn tại (Existing DB), CSDL mới tạo (Fresh DB), và môi trường kiểm thử tự động (Testcontainers).
  3. Cần tính toán rủi ro DDL Implicit Commit trong MySQL khi migration gặp lỗi.
- **Phương án đề xuất (`PROPOSED`):**
  - **Sử dụng Flyway Community Edition**:
    * Đóng gói cấu trúc: `src/main/resources/db/migration/`
      - `V1__init_baseline_schema.sql`: Snapshot nguyên bản DDL Pha 1 (`schema.sql` hiện hữu).
      - `V2__phase2_concurrency_and_constraints.sql`: Thêm 3 cột `version`, 5 ràng buộc `CHECK`, 3 chỉ mục composite.
  - **Xử lý CSDL đã tồn tại (Existing Databases):**
    * Cấu hình: `spring.flyway.baseline-on-migrate: true`, `spring.flyway.baseline-version: 1`.
    * Flyway tự động ghi nhận schema hiện tại là V1, sau đó chỉ áp dụng bản cập nhật V2.
    * Thực hiện preflight check kiểm tra dữ liệu cũ không vi phạm CHECK constraint trước khi migrate.
  - **Xử lý CSDL mới & Testcontainers:**
    * Chạy tuần tự V1 $\to$ V2 trên CSDL trắng.
    * Dữ liệu mẫu `seed.sql` được tách rời khỏi migration, nạp độc lập trong profile test/dev.
  - **Kiểm soát sự cố DDL Implicit Commit:**
    * MySQL tự động commit từng câu lệnh DDL. Do đó, script V2 được chia nhỏ thành các câu lệnh an toàn, có kịch bản chạy thử (dry-run) trên disposable container, và chuẩn bị sẵn script rollback thủ công `U2__phase2_rollback.sql` kèm bản sao lưu `mysqldump` bắt buộc trước khi chạy.
- **Hệ quả nếu không chốt:** Gây lệch pha schema (schema drift) giữa local, CI runner và Kaggle container; nguy cơ hỏng CSDL khi chạy migration lỗi mà không thể rollback.

---

### `OD-06`: Giới hạn của hành vi retry bằng `EMPTY_CART` & hoãn lại Idempotency-Key
- **Trạng thái:** **`DEFERRED`** (Đề xuất hoãn lại sang các pha sau, chờ Chủ dự án duyệt)
- **Vấn đề kỹ thuật:**
  1. Trong Pha 1, khi checkout thành công, giỏ hàng bị xóa trong cùng transaction. Nếu client bị mất mạng và bấm đặt hàng lại, giỏ hàng đã rỗng khiến hệ thống trả về HTTP 400 `EMPTY_CART`.
  2. Báo cáo trước đây từng gọi đây là "idempotency an toàn". Tuy nhiên, đây **chưa phải là Idempotency hoàn chỉnh**:
     - Client không nhận được kết quả của đơn hàng vừa tạo (`OrderDto`).
     - Client không biết đơn đã được tạo hay chưa nếu không chủ động gọi `GET /api/orders`.
     - Nếu khách hàng bấm thêm món mới vào giỏ rồi mới retry, hệ thống sẽ tạo ra đơn hàng mới thứ hai.
- **Phương án đề xuất (`DEFERRED`):**
  - **HOÃN LẠI (DEFERRED) việc triển khai Idempotency-Key ở Pha 2.**
  - Không tạo thêm bảng `idempotency_records` để giữ phạm vi đồ án sinh viên tinh gọn, tập trung 100% vào việc sửa lỗi concurrency cốt lõi của `Food`, `Cart`, `Order`.
  - **Minh bạch hóa hợp đồng hiện tại:** Tài liệu hóa chính xác trong OpenAPI spec rằng hệ thống hiện tại chưa hỗ trợ header `Idempotency-Key`. Khi client gặp lỗi mạng hoặc timeout ở bước checkout, client cần gọi `GET /api/orders` để kiểm tra đơn hàng đã được tạo thành công hay chưa trước khi thao tác lại giỏ hàng.
- **Hệ quả nếu không chốt:** Mở rộng phạm vi đồ án không cần thiết, làm loãng nguồn lực tập trung vào các bài kiểm thử concurrency P0.

---

## 13. QUẢN TRỊ RỦI RO & BIỆN PHÁP KIỂM SOÁT

| Mã Rủi Ro | Tên Rủi Ro Kỹ Thuật | Xác Suất | Tác Động | Biện Pháp Kiểm Soát & Giảm Thiểu Cụ Thể |
| :---: | :--- | :---: | :---: | :--- |
| **`RSK-01`** | **JPA Stale Flush đè Atomic SQL** | Cao | Critical | Không lạm dụng `clearAutomatically = true`. Thực thi Atomic SQL trừ kho trước khi nạp entity vào Persistence Context; cập nhật `version = version + 1` ở mọi câu lệnh SQL. |
| **`RSK-02`** | **Phá vỡ tính tương thích API** | Trung bình | High | Duy trì nguyên vẹn 18 URL endpoints, HTTP methods, và cấu trúc DTO; chạy bộ test WebMvc sau mỗi commit. |
| **`RSK-03`** | **Chỉ sửa cancel PENDING, phá vỡ cancel của Employee** | Cao | High | Kiểm tra nghiêm ngặt ma trận `canMove()`; bảo đảm Employee tiếp tục hủy được đơn `CONFIRMED` và `PROCESSING`. |
| **`RSK-04`** | **Khóa ngoại tự động tạo S-Lock gây Deadlock** | Cao | High | Luôn sắp xếp danh sách món theo `food_id ASC` và tuân thủ thứ tự khóa toàn cục: `users` $\to$ `foods (ASC)` $\to$ `orders`. |
| **`RSK-05`** | **Migration DDL thất bại giữa chừng trên MySQL** | Trung bình | High | Kiểm tra preflight dữ liệu trước khi migrate; MySQL có implicit commit nên phải chuẩn bị sẵn script rollback thủ công `U2__*.sql`. |
| **`RSK-06`** | **Ngộ nhận 90 tests PASS là concurrency đã an toàn** | Cao | High | Duy trì 90 baseline tests làm lưới an toàn hồi quy, đồng thời bắt buộc vượt qua bộ kiểm thử `ConcurrencyCorrectnessTests` mới. |
| **`RSK-07`** | **So sánh khập khiễng giữa Local và Kaggle** | Cao | High | Nghiêm cấm lấy số liệu local để so sánh với Kaggle; bài benchmark đối chứng cuối cùng phải chạy trên cùng điều kiện phần cứng Kaggle. |
| **`RSK-08`** | **Rò rỉ Secret Keys hoặc Private Files lên Git** | Trung bình | Critical | Cấu hình `.git/info/exclude` bảo vệ vĩnh viễn các file `.pem` và các tệp ghi chú cục bộ; chạy script secret scan trước khi tạo PR. |

---

## 14. KẾ HOẠCH ĐÁNH GIÁ & BENCHMARK SAU TRIỂN KHAI

> [!IMPORTANT]
> **Hoạt động benchmark tải trên Kaggle CPU thuộc Giai đoạn Đánh giá Hiệu quả Sau Triển Khai (Cổng G3)**. Tuyệt đối không chạy benchmark trong quá trình lập đặc tả và thiết kế.

### Quy trình đo đạc định lượng sau khi code hoàn chỉnh:
1. **Khóa mốc mã nguồn (Lock Versions):**
   - Bản đối chứng Pha 1: Tag `p1-frozen-for-phase2` (`510f6415`).
   - Bản cải tiến Pha 2: Commit cuối cùng của Pha 2 sau khi vượt qua Cổng G2 (100% tests PASS).
2. **Chuẩn hóa môi trường Kaggle Cloud:**
   - Sử dụng chung cấu hình: Ubuntu 22.04, 4 vCPU chia sẻ, 30 GB RAM, Java 21, MySQL 8.4 service, k6 v0.56.0.
   - Trạng thái CSDL ban đầu được reset về đúng snapshot D0 chuẩn thông qua `scripts/reset-db.sql`.
3. **Thực thi các kịch bản đối chứng độc lập:**
   - **Kịch bản B0 (Historical Baseline):** Đối chứng trực tiếp với mốc 99.48 RPS lịch sử.
   - **Kịch bản B1 (Catalog Read):** Đo lường thông lượng đọc danh mục khi không bị tải CPU của BCrypt.
   - **Kịch bản B5 (Order Listing N+1):** Đo lường sự suy giảm số lượng câu lệnh SQL và độ trễ P95 sau khi triệt tiêu N+1 query.
   - **Kịch bản B6 (Checkout Contention):** Đo lường tỷ lệ checkout thành công (Successful Orders/s) và khẳng định loại trừ hoàn toàn lỗi Deadlock 500.
   - **Kịch bản B7 (Realistic Mixed Workload):** Đánh giá năng lực tổng thể của hệ thống dưới mô hình truy cập thực tế.
4. **Báo cáo Bóc Tách Tác Động (Ablation Study):**
   - Báo cáo riêng biệt: Thông lượng HTTP RPS vs Thông lượng đơn hàng thành công (Successful Orders/s).
   - Bảng phân bổ mã lỗi (phân biệt lỗi nghiệp vụ dự kiến `409 INSUFFICIENT_STOCK` với lỗi hệ thống `500 INTERNAL_ERROR`).
   - Số liệu sử dụng tài nguyên (CPU utilization, GC Pause, DB connection pool waits).

---

## 15. MA TRẬN TRUY VẾT TOÀN DIỆN (TRACEABILITY MATRIX)

Ma trận dưới đây liên kết xuyên suốt từ Khiếm khuyết Pha 1 $\longrightarrow$ Yêu cầu Pha 2 $\longrightarrow$ Nhiệm vụ Backlog $\longrightarrow$ Ca kiểm thử $\longrightarrow$ Tiêu chí nghiệm thu:

| Khiếm Khuyết Pha 1 (Finding) | Yêu Cầu Pha 2 (Requirement) | Mã Task Backlog | Ca Kiểm Thử (Test Case) | Tiêu Chí Nghiệm Thu (Acceptance Criterion) |
| :--- | :--- | :---: | :--- | :--- |
| **F-01: Bán vượt tồn kho (Overselling)** | `REQ-P0-01: Atomic Inventory Reservation` | `IMP-03` | `TC-01`, `TC-02`, `TC-03` | 100 luồng đặt kho 10 $\to$ bán đúng 10, tồn không âm, zero overselling. |
| **F-02: Deadlock 1213 khi Checkout** | `REQ-P0-01`, `REQ-P0-05`, `REQ-P0-08` | `IMP-03`, `05`, `07` | `TC-16`, `TC-17` | Checkout món đảo thứ tự không bị Deadlock 1213; zero lỗi HTTP 500. |
| **F-03: Lost Update giỏ hàng** | `REQ-P0-02: Cart Concurrency Protection` | `IMP-04` | `TC-10`, `TC-11` | 5 luồng cùng thêm +1 từ 1 cho kết quả chính xác bằng 6. |
| **F-04: Xung đột trạng thái hủy đơn** | `REQ-P0-03: Order Lifecycle & Single Refund` | `IMP-05` | `TC-05`, `TC-06`, `TC-08` | 2 luồng cancel đồng thời $\to$ hoàn kho đúng 1 lần; Employee hủy được CONFIRMED. |
| **F-05: Admin ghi đè mất tồn kho** | `REQ-P0-04: Admin Stock Mutation Contract` | `IMP-06` | `TC-14`, `TC-15` | Admin update gặp checkout không làm mất tồn; stale version bị chặn 409. |
| **F-06: Hai checkout cùng một giỏ** | `REQ-P0-02: Cart Concurrency Protection` | `IMP-04` | `TC-04` | Đúng 1 đơn thành công, đơn kia nhận lỗi hợp lệ; không sinh 2 đơn trùng. |
| **F-07: Thiếu xử lý lỗi 409 toàn diện** | `REQ-P0-05: Concurrency Error Handling` | `IMP-07` | `TC-18` | Root cause deadlock và optimistic locking được ánh xạ chính xác sang HTTP 409. |
| **F-08: Vấn nạn N+1 Query (16 SQL/req)** | `REQ-P0-07: Order Listing Query Opt` | `IMP-09` | `TC-19` | 1 request lấy danh sách 20 đơn sinh $\le 3$ câu lệnh SQL trên MySQL ($O(1)$). |
| **F-09: Quét bảng khi tìm kiếm món** | `REQ-P1-01: Catalog Search & Composite Index` | `IMP-10` | `TC-20` | Giữ nguyên ngữ nghĩa tiếng Việt; tận dụng composite index khi lọc category. |
| **F-10: CSDL thiếu ràng buộc CHECK** | `REQ-P0-06: Database Integrity Migration` | `IMP-01` | `TC-21`, `TC-22` | Chèn trực tiếp `stock_quantity = -1` bị MySQL từ chối bởi CHECK constraint. |
| **F-11: Thiếu cơ chế Versioned Migration** | `REQ-P0-06: Database Integrity Migration` | `IMP-01` | `TC-21`, `TC-22` | Nâng cấp CSDL từ Pha 1 lên Pha 2 mượt mà qua Flyway, bảo toàn 100% dữ liệu cũ. |
| **F-15: Forensic probe bị hiểu nhầm** | `REQ-P0-08: Positive Concurrency Suite` | `IMP-02` | `TC-01` đến `TC-18` | Bộ test concurrency mới với assertions tích cực PASS 100%. |

---

## 16. CHECKLIST PHÊ DUYỆT CỔNG G0/G1 & BÀN GIAO TRIỂN KHAI

### 16.1. Checklist Dành Cho Chủ Dự Án (Product Owner / Tech Lead)
- [ ] Xác nhận kiến trúc mục tiêu: **Layered Monolith**, không phân tán, không Redis/Kafka.
- [ ] Phê duyệt việc giữ nguyên 100% hợp đồng của 18 REST APIs Pha 1.
- [ ] Xem xét và phê duyệt `OD-01`: Phương án phối hợp Atomic Conditional Update và Persistence Context cho tồn kho `Food`.
- [ ] Xem xét và phê duyệt `OD-02`: Phương án bổ sung `expectedVersion` cho Admin PUT stock và kế hoạch chuyển đổi.
- [ ] Xem xét và phê duyệt `OD-03`: Phương án Lock Anchor trên dòng `users` cho toàn bộ đường ghi giỏ hàng và checkout.
- [ ] Xem xét và phê duyệt `OD-04`: Phương án Conditional Status Update cho vòng đời đơn và hoàn kho đúng 1 lần.
- [ ] Xem xét và phê duyệt `OD-05`: Phương án Flyway Migration cho CSDL cũ, CSDL mới và Testcontainers.
- [ ] Xem xét và phê duyệt `OD-06`: Phương án hoãn lại (Deferred) Idempotency-Key ở Pha 2.
- [ ] Ký duyệt chuyển trạng thái tài liệu từ `READY_FOR_APPROVAL` sang `APPROVED_FOR_IMPLEMENTATION`.

### 16.2. Checklist dành cho kỹ sư phát triển trước khi code
- [ ] Đang làm việc trên nhánh `TungBeng`, mốc xuất phát từ tag `p1-frozen-for-phase2` (`510f6415`).
- [ ] Chạy kiểm thử hồi quy ban đầu: `.\mvnw.cmd test` đạt chính xác **90/90 Tests PASS**.
- [ ] Đọc và hiểu rõ 16 nhiệm vụ Backlog (`IMP-00` đến `IMP-15`) và sơ đồ phụ thuộc.
- [ ] Tuân thủ kỷ luật: Không sửa BCrypt cost, không xóa test cũ, không commit secrets, không push trực tiếp.
- [ ] Thực hiện lần lượt từng nhiệm vụ, tích hợp nhỏ và chạy test sau mỗi bước.

---

**KẾT THÚC ĐẶC TẢ YÊU CẦU & THIẾT KẾ PHA 2.**
*Tài liệu đã hoàn thiện vòng hiệu đính cuối cùng, sẵn sàng trình phê duyệt.*
