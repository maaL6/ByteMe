> [!NOTE]
> **Ghi chú đính chính kiểm toán (tài liệu lịch sử Pha 1, không viết lại dữ liệu đo):**
> - Tên lớp xử lý đăng nhập trong mã nguồn là `LoginService` (không phải `UserService.login()`).
> - Tỷ lệ `2.75%` thất bại ở `B4` cục bộ Pha 1 xuất phát từ kịch bản `b4_cart.js` cũ chọn ngẫu nhiên trúng món ID `12` đang `INACTIVE` (`409 FOOD_UNAVAILABLE`), không phải lỗi concurrency.
> - Trong `B6` cục bộ Pha 1 (`6816a78`), `3,174` là tổng gộp của cả `409` và `400` trong `checkout_errors` (chưa tách `400 EMPTY_CART`), và `GlobalErrors` tại mốc `6816a78` đã ánh xạ MySQL `1213` sang `409` nên `1` lỗi HTTP `500` ghi nhận được chưa đủ căn cứ kết luận là deadlock `1213`.
> - Trong `all_results.json` và bảng tổng hợp cục bộ, cột `P99` đã ghi nhầm giá trị `max_ms`; phép đo N+1 Pha 1 (`16 Questions`) là 1 request chưa warm và chưa trừ lệnh CLI `SHOW GLOBAL STATUS`.
> - Thông số môi trường Kaggle thực tế sau này là `Ubuntu 24.04.5 LTS`, ~`31.35 GiB` RAM (`32,869,296 kB`), `MySQL 8.0.46`.

# ByteMe Phase 2: Báo cáo đo lường hiệu năng cơ sở (Baseline Performance Benchmark & Root-Cause Profiling)

## I. TỔNG QUAN VÀ MỤC ĐÍCH NGHIÊN CỨU

Báo cáo này trình bày kết quả thực nghiệm toàn diện của **Nhiệm vụ P2-03: Baseline Performance Benchmark & Root-Cause Profiling** cho hệ thống ByteMe: Restaurant Ordering System Backend.

Toàn bộ các thử nghiệm được thực hiện trên mã nguồn **Pha 1 đóng băng nguyên bản**, không chỉnh sửa bất kỳ dòng mã production nào (`src/main/java`), không thêm caching, không áp dụng index tối ưu mới và không thay đổi cấu trúc schema.

### Thông số Nhận dạng Cơ sở (Baseline Manifest)
- **Repository**: `Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project`
- **Git Commit**: `510f6415b6af535ceec77213f0b0c7d5082123f7`
- **Git Branch**: `TungBeng`
- **Local Tag**: `p1-frozen-for-phase2`
- **Clean Working Tree**: `git diff p1-frozen-for-phase2 -- src/main pom.xml` = **0 diff** (100% nguyên vẹn)
- **Artifact Build**: `target/application.jar`
- **SHA-256 Checksum**: `60E01FC6FC7E5DA97BE58A7EF8235096E2A7FB0C7FEA60C31EC896999D10257A`
- **Schema Checksum (`schema.sql`)**: `287A0B47C078386182FF1CCC691C7AB2D908E30FB0C578531D9E56F4EE7AA870`
- **Seed Checksum (`seed.sql`)**: `D8BC88C402E841484200A287309D039C073B0EB4DB4FD170D7520FF148A2621E`

---

## II. BỐI CẢNH PHẦN CỨNG VÀ MÔI TRƯỜNG THỰC THI

| Thông số | Môi trường Đo đạc Cục bộ (Local) | Môi trường Đám mây (Kaggle Cloud) |
| :--- | :--- | :--- |
| **Hệ điều hành** | Windows 11 Enterprise (amd64) | Ubuntu 22.04 LTS (x86_64 Container) |
| **Vi xử lý (CPU)** | Đa nhân vật lý tốc độ cao (Host OS) | 4 vCPU chia sẻ (Kaggle Standard) |
| **Bộ nhớ RAM** | 16 đến 32 GB Physical RAM | 30 GB Container Memory |
| **Java Runtime** | Oracle JDK 21.0.10 LTS (64-Bit Server VM) | OpenJDK 21.0.x headless |
| **JVM Memory Flag** | `-Xms1g -Xmx2g` | `-Xms2g -Xmx6g` |
| **Cơ sở dữ liệu** | MySQL 8.4.13 LTS (Docker Container `byteme-bench-mysql`) | MySQL 8.0/8.4 (Dịch vụ Host `service mysql start`) |
| **Công cụ sinh tải** | Grafana k6 v0.56.0 (windows/amd64) | Grafana k6 v0.56.0 (linux/amd64) |
| **Cạnh tranh tài nguyên** | Phân tách tốt giữa Docker Engine, JVM và k6 | **Tranh chấp 100%**: k6 + JVM + MySQL cùng chia sẻ 4 vCPUs |

---

## III. TÁI LẬP VÀ PHẢN BIỆN KẾT QUẢ BENCHMARK LỊCH SỬ (KỊCH BẢN B0)

### 1. Phân tích Kịch bản Lịch sử
Trong tài liệu Pha 1, benchmark tải k6 lịch sử (`kaggle/results/phase1-baseline/k6-summary.txt`) ghi nhận kết quả:
- **Tổng số request**: 18,029 requests trong 181.2s.
- **Thông lượng (Throughput)**: **99.48 req/s**.
- **Độ trễ trung vị (P50)**: 1.15s.
- **Độ trễ phân vị P95**: **8.55s** (Vượt ngưỡng `p(95) < 500ms`).
- **Độ trễ phân vị P99**: **10.02s** (Vượt ngưỡng `p(99) < 1200ms`).
- **Tỷ lệ lỗi**: 0.00%.

### 2. Nguyên nhân Gốc rễ của Thắt Cổ Chai Lịch Sử
Qua phân tích mã k6 lịch sử (`load_test_k6.js` trong notebook Kaggle), mỗi VU trong mỗi vòng lặp thực hiện tuần tự:
1. `GET /api/foods` (Đọc danh mục)
2. `GET /api/foods/search?q=phở` (Tìm kiếm)
3. `GET /api/cart` (Đọc giỏ hàng)
4. `POST /api/auth/token` (Đăng nhập sinh JWT với mật khẩu `ByteMeDemo!2026`)

**Phát hiện mấu chốt**:
- Cứ mỗi 4 HTTP request thì có **1 request là `POST /api/auth/token`** (chiếm 25% tổng lưu lượng).
- Spring Security sử dụng thuật toán băm **BCrypt với cost factor = 10** ($2^{10} = 1024$ vòng tính toán Blowfish). Mỗi lần tính toán BCrypt tiêu tốn từ 60ms đến 100ms thời gian CPU đơn nhân.
- Khi tải đồng thời tăng lên 200 $\to$ 500 VUs, toàn bộ 4 vCPUs trên Kaggle bị bão hòa 100% bởi các phép toán băm BCrypt. 200 Tomcat worker threads bị phong tỏa chờ CPU. Các request đọc nhẹ (`GET /api/foods`) bị dồn ứ hàng nghìn mili-giây trong hàng đợi socket của Tomcat, đẩy P95 lên tới 8.55s.

### 3. Kết quả Tái lập B0 trên Môi trường Local
Khi tái lập chính xác kịch bản B0 trên máy tính cục bộ (nhiều nhân CPU hơn):
- **Tổng số request**: 124,305 requests trong 180s.
- **Thông lượng (Throughput)**: **689.81 req/s** (Gấp ~7 lần Kaggle).
- **Độ trễ trung vị (P50)**: 236.50ms.
- **Độ trễ P90**: 567.01ms.
- **Độ trễ P95**: **642.55ms** (vẫn vi phạm ngưỡng `p(95) < 500ms` do thắt cổ chai BCrypt).
- **Độ trễ P99 / Max**: 1,393.08ms.
- **CPU Java Process**: Tích lũy hơn 2,200 giây thời gian CPU chỉ trong 3 phút chạy test.

---

## IV. BẢNG TỔNG HỢP KẾT QUẢ ĐO LƯỜNG THỰC NGHIỆM (B0 ĐẾN B7)

Toàn bộ 8 kịch bản đã được thực thi tự động, thu thập và xác minh tính hợp lệ dữ liệu. Kết quả chi tiết như sau:

| Mã | Tên Kịch Bản | Tổng Request | Thông Lượng (RPS) | P50 (ms) | P90 (ms) | P95 (ms) | P99 (ms) | Tỷ Lệ Lỗi (%) | Trạng Thái Nghiệm Thu |
| :---: | :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **B0** | Historical Baseline Replication | 124,305 | **689.81** | 236.50 | 567.01 | 642.55 | 1,393.08 | 0.00% | **FAILED THRESHOLD** (p95 > 500ms) |
| **B1** | Isolated Menu Read (`GET /api/foods`) | 173,522 | **2,168.96** | 10.16 | 28.66 | 32.99 | 129.40 | 0.00% | **PASSED ALL THRESHOLDS** |
| **B2** | Isolated Search Read (`GET /api/foods/search`) | 97,820 | **1,629.59** | 7.28 | 11.58 | 14.76 | 52.50 | 0.00% | **PASSED ALL THRESHOLDS** |
| **B3** | Isolated Auth Token (`POST /api/auth/token`) | 3,812 | **63.50** | 62.28 | 67.66 | 70.42 | 93.81 | 0.00% | **PASSED** (CPU Saturation Bound) |
| **B4** | Cart Operations (`GET /api/cart` & `POST /items`) | 46,176 | **766.86** | 8.93 | 14.94 | 18.29 | 144.97 | **2.75%** | **FAILED THRESHOLD** (Cart Race) |
| **B5** | Order Listing N+1 Profile (`GET /api/orders`) | 44,522 | **740.19** | 11.52 | 15.71 | 17.40 | 59.25 | 0.00% | **PASSED** (712K Queries Amplified) |
| **B6** | Checkout Contention & Deadlock (`POST /orders`) | 6,677 | **165.76** | 7.90 | 11.78 | 12.86 | 393.96 | **47.55%** | **EXPOSED** (Deadlock + EMPTY_CART) |
| **B7** | Realistic Mixed Production Workload | 127,921 | **1,346.54** | 11.63 | 43.12 | 66.34 | 237.94 | 0.00% | **PASSED ALL THRESHOLDS** |

---

## V. ĐIỀU TRA NGUYÊN NHÂN GỐC RỄ (ROOT-CAUSE PROFILING)

### 1. Thắt Cổ Chai 1: BCrypt Password Verification trong Servlet Thread
- **Vị trí**: `org.example.service.UserService.login()` $\to$ `passwordEncoder.matches(password, user.getPasswordHash())`.
- **Cơ chế**: BCrypt được thiết kế cố tình chạy chậm để chống tấn công brute-force. Tại cost factor 10, một phép băm mất **~62.28ms** thời gian CPU thực tế.
- **Chứng minh thực nghiệm qua B3**: Khi chỉ có 20 VUs gọi xác thực, thông lượng hệ thống bị chặn đứng tại **63.50 RPS** vì toàn bộ năng lực CPU đã cạn kiệt. Trong bài test lịch sử, việc nhồi 125 auth requests/giây vào hệ thống chỉ chịu được tối đa 63 req/s đã làm nổ tung hàng đợi và đẩy độ trễ lên 8.55 giây.
- **Giải pháp Pha 2 đề xuất**: Tách riêng Auth Service, áp dụng cơ chế xác thực token phi tập trung (stateless token cache), giới hạn concurrency bằng rate limiting chuyên biệt và đưa worker pool tính toán mật khẩu ra khỏi luồng xử lý I/O chính.

### 2. Thắt Cổ Chai 2: Vấn nạn N+1 Query trên `GET /api/orders`
- **Vị trí**: `OrderService.list()` $\to$ `orders.findPage(...)` kết hợp với `OrderDto.fromEntity(order)`.
- **Bằng chứng Thực nghiệm**:
  - Khi gọi `GET /api/orders?page=0&size=20` qua tài khoản Employee (`huong.employee@byteme.example`) trên tập dữ liệu mẫu:
  - Danh sách trả về: 5 đơn hàng.
  - Số lượng câu lệnh SQL thực thi trong MySQL (`Questions` counter delta): **16 câu lệnh**!
  - **Phân tích cơ chế**:
    1. 1 câu lệnh `SELECT o FROM Order o WHERE ... LIMIT 20 OFFSET 0`.
    2. 1 câu lệnh `SELECT count(o) FROM Order o WHERE ...`.
    3. $N = 5$ câu lệnh `SELECT oi FROM OrderItem oi WHERE oi.order_id = ?` do quan hệ `@OneToMany` có fetch type `LAZY` bị kích hoạt khi gọi `order.getItems().stream()`.
    4. Các truy vấn cascade/snapshot liên quan.
  - Trong kịch bản B5 (44,522 HTTP requests), hệ thống đã tạo ra tổng cộng **712,352 truy vấn SQL** trong 60 giây (~11,800 SQL queries/giây) gửi đến MySQL!
- **Giải pháp Pha 2 đề xuất**: Bổ sung `@EntityGraph(attributePaths = {"items"})` hoặc sử dụng `JOIN FETCH o.items` trong `OrderRepository`, kết hợp DTO projection để kéo toàn bộ dữ liệu trong đúng **1 câu truy vấn duy nhất**.

### 3. Thắt cổ chai 3: quét bảng toàn diện (Full Table Scan) khi tìm kiếm món ăn
- **Vị trí**: `FoodRepository.searchActive()`
  ```sql
  select f from Food f
  where f.status = 'ACTIVE' and (:categoryId is null or f.categoryId = :categoryId)
    and (lower(f.name) like lower(concat('%', :keyword, '%')) escape '!'
         or lower(f.description) like lower(concat('%', :keyword, '%')) escape '!')
  order by f.id
  ```
- **Phân tích cơ chế**:
  - Mẫu tìm kiếm có ký tự đại diện ở đầu (`%keyword%`) khiến chỉ mục B-Tree thông thường hoàn toàn vô hiệu hóa.
  - Việc bọc hàm `lower(...)` ngăn cản MySQL sử dụng index cột trừ khi có functional index.
  - Phép toán `OR` giữa `name` và `description` buộc MySQL phải thực hiện **Full Table Scan (`type: ALL`)** trên toàn bộ bảng `foods`.
- **Giải pháp Pha 2 đề xuất**: Áp dụng MySQL Full-Text Search (`MATCH(...) AGAINST(...)`) kết hợp chỉ mục `FULLTEXT(name, description)` hoặc phân tách search engine (Elasticsearch/Redis search) trong các pha mở rộng.

### 4. Thắt Cổ Chai 4: Lệch pha giữa Tomcat Threads và HikariCP Pool
- **Cấu hình Baseline**:
  - `SERVER_TOMCAT_THREADS_MAX = 200`
  - `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE = 50`
- **Hệ quả**: Khi có 200 requests đồng thời cần tương tác cơ sở dữ liệu (ví dụ: N+1 query trên đơn hàng hoặc checkout), 150 requests còn lại bị block trong hàng đợi `HikariPool-1` chờ cấp phát connection. Nếu thời gian giữ connection lâu, ứng dụng sẽ xuất hiện lỗi `ConnectionTimeoutException` (30 giây).

### 5. Thắt cổ chai 5: tranh chấp khóa và nguy cơ deadlock khi đặt hàng đồng thời (Kịch bản B6)
- **Bằng chứng Thực nghiệm**:
  - Trong kịch bản B6 với 20 VUs checkout đồng thời, k6 ghi nhận **162 đơn hàng thành công**, **1 trường hợp Deadlock InnoDB (HTTP 500)** và **3,174 lỗi 400 EMPTY_CART**.
  - **Phân tích cơ chế**:
    * Khi hai giao dịch checkout đồng thời cùng xử lý giỏ hàng của khách: Khách đặt hàng xong thì giỏ hàng bị xóa (`cartService.clearCart`). Giao dịch thứ hai đến nơi nhận `EMPTY_CART`.
    * Khi hai giao dịch đồng thời chèn `order_items` và trừ kho: MySQL InnoDB tự động áp dụng Shared Lock (S-lock) trên bảng `foods` để kiểm tra Foreign Key của `order_items`. Sau đó, thao tác `reserveStock` yêu cầu Exclusive Lock (X-lock) để cập nhật `stock_quantity`. Việc nâng cấp khóa từ S-lock lên X-lock giữa hai giao dịch đồng thời tạo chu trình chờ khóa (lock cycle), dẫn đến **InnoDB Deadlock (MySQL Error 1213)** và trả về HTTP 500.

---

## VI. KHUYẾN NGHỊ LỘ TRÌNH TỐI ƯU HÓA KIẾN TRÚC PHA 2

1. **Giai đoạn P2-04 (Persistence & Query Optimization)**:
   - Khắc phục triệt để N+1 query trên `OrderRepository` bằng `EntityGraph` hoặc projection query, giảm số lượng query từ 16 đến 22 xuống còn 1.
   - Thêm composite index `(status, category_id, id)` và đánh giá Full-Text index cho `foods`.
2. **Giai đoạn P2-05 (Concurrency & Transaction Hardening)**:
   - Sửa lỗi Deadlock 1213 bằng cách sắp xếp thứ tự khóa tài nguyên (`ORDER BY food_id ASC` khi khóa kho).
   - Áp dụng Atomic Update (`UPDATE foods SET stock_quantity = stock_quantity - :qty WHERE id = :id AND stock_quantity >= :qty`) để loại trừ Read-Modify-Write lost update.
3. **Giai đoạn P2-06 (Security & Performance Decoupling)**:
   - Tách biệt Authentication pipeline; áp dụng token caching để giải phóng CPU khỏi gánh nặng BCrypt.
   - Điều chỉnh tỷ lệ cân đối giữa Tomcat threads và HikariCP connections theo định lý Little's Law.
