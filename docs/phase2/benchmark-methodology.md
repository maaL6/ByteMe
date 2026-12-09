# ByteMe Phase 2: Benchmark Methodology & Performance Evaluation Standard

## 1. Mục đích và Phạm vi

Tài liệu này xác định phương pháp luận chuẩn mực, có tính lặp lại (reproducibility) và căn cứ thực nghiệm (evidence-based) nhằm đo lường, phân tích và đánh giá hiệu năng hệ thống ByteMe Backend (Phase 1 Baseline) trước khi triển khai các cải tiến kiến trúc Pha 2.

Mọi thử nghiệm phải tuân thủ nghiêm ngặt nguyên tắc:
1. **Zero Production Modification**: Không chỉnh sửa mã nguồn nghiệp vụ `src/main/java` hoặc schema gốc để "tối ưu trước".
2. **Deterministic Reset**: Trạng thái cơ sở dữ liệu phải được đưa về đúng snapshot D0 chuẩn thông qua `scripts/reset-db.sql` trước và giữa các kịch bản kiểm thử ghi (write workloads).
3. **Phân tách rạch ròi giữa môi trường cục bộ (Local) và Kaggle Cloud**: Mọi số liệu đo đạc phải ghi rõ thông số phần cứng, hệ điều hành và cấu hình runtime tương ứng.

---

## 2. Kiến trúc hệ thống kiểm thử (System Under Test - SUT)

### 2.1. Thành phần kiến trúc

```
+--------------------------------------------------------------------------+
|                     Load Generation Engine (k6 v0.56.0)                  |
|          Multi-scenario VUs / Arrival-Rate / In-Memory Token Cache       |
+--------------------------------------------------------------------------+
                                     | HTTP/1.1 (REST JSON)
                                     v
+--------------------------------------------------------------------------+
|                     Application Runtime (Spring Boot 3.5.16)             |
|  - JDK 21.0.10 LTS HotSpot VM (G1GC / JFR Profiling)                     |
|  - Embedded Apache Tomcat 10.1.55 (Max Threads: 200)                     |
|  - Spring Security + Nimbus JWT (RS256 2048-bit, BCrypt Cost 10)         |
|  - Spring Data JPA / Hibernate 6.6                                       |
|  - HikariCP Connection Pool (Max: 50, Timeout: 30s)                      |
+--------------------------------------------------------------------------+
                                     | JDBC (TCP 3306)
                                     v
+--------------------------------------------------------------------------+
|                     Database Engine (MySQL 8.4 LTS)                      |
|  - Engine: InnoDB (utf8mb4_0900_as_ci)                                   |
|  - Isolation Level: REPEATABLE READ                                      |
|  - Transactional DML Reset Harness (FOREIGN_KEY_CHECKS=1)                |
+--------------------------------------------------------------------------+
```

### 2.2. So sánh Môi trường Thực thi: Local vs Kaggle Cloud

| Đặc tính kỹ thuật | Môi trường Local (Windows) | Môi trường Kaggle Cloud (Linux) |
| :--- | :--- | :--- |
| **Hệ điều hành** | Windows 11 Enterprise AMD64 | Ubuntu 22.04 LTS x86_64 Container |
| **CPU Allocation** | Host CPU đa nhân vật lý | 4 vCPU chia sẻ (Kaggle Standard) |
| **RAM Allocation** | 16 đến 32 GB Host RAM | 30 GB Container RAM |
| **MySQL Deployment** | Docker Desktop (Container `byteme-bench-mysql`) | Dịch vụ nội bộ `service mysql start` (không Docker) |
| **Java Runtime** | Oracle JDK 21.0.10 LTS | OpenJDK 21 headless |
| **Cạnh tranh tài nguyên** | Phân tách tốt giữa Docker VM và tiến trình k6 | Cả 3 tiến trình (MySQL, JVM, k6) tranh chấp 4 vCPUs |

> [!WARNING]
> Trên môi trường Kaggle Cloud, việc chạy đồng thời k6 (500 VUs), Spring Boot (Tomcat 200 threads + BCrypt) và MySQL daemon trên đúng 4 vCPU dẫn đến hiện tượng **CPU Starvation** nghiêm trọng. Do đó, các kịch bản kiểm thử tải nặng cần được phân tích phân tầng thay vì gộp chung một bài test đơn lẻ.

---

## 3. Ma trận kịch bản đo lường (Benchmark Suite Matrix: B0 đến B7)

Bộ công cụ kiểm thử được chuẩn hóa thành 8 kịch bản chuyên biệt:

### B0: Historical Compatible Baseline
- **Mục tiêu**: Tái lập chính xác 100% điều kiện của bài test lịch sử tại Kaggle Phase 1 nhằm kiểm chứng các kết luận về hiệu năng cũ.
- **Kịch bản**: 50 VUs (30s) $\to$ 200 VUs (60s) $\to$ 500 VUs (60s) $\to$ 0 (30s).
- **Vòng lặp VU**: `GET /api/foods` $\to$ `GET /api/foods/search?q=phở` $\to$ `GET /api/cart` $\to$ `POST /api/auth/token` $\to$ `sleep(0.1s)`.
- **Đặc điểm**: Mỗi vòng lặp thực hiện 1 lần xác thực mật khẩu BCrypt (chiếm 25% tổng số HTTP request).

### B1: Isolated Catalog Menu Read (`GET /api/foods`)
- **Mục tiêu**: Đo lường thông lượng đọc danh mục món ăn thuần túy khi không bị ảnh hưởng bởi tải CPU của BCrypt.
- **Tải trọng**: Ramp-up từ 50 lên 300 VUs.
- **Dữ liệu kỳ vọng**: Mảng 17 món ăn `ACTIVE`, định dạng JSON, status code 200.

### B2: Isolated Search Read (`GET /api/foods/search?q=...`)
- **Mục tiêu**: Đánh giá chi phí truy vấn `LIKE %q%` của JPA/Hibernate trên bảng `foods` không có Full-Text index.
- **Dữ liệu tìm kiếm**: Xoay vòng ngẫu nhiên tập từ khóa tiếng Việt (`phở`, `bún`, `cơm`, `trà`, `gà`, `bò`, `bánh`, `chả`).

### B3: Isolated Auth & BCrypt CPU Saturation (`POST /api/auth/token`)
- **Mục tiêu**: Đo lường chính xác giới hạn tính toán mật khẩu BCrypt cost 10 trên CPU, xác định điểm bão hòa của Tomcat worker threads khi xử lý hàm băm mã hóa.
- **Tải trọng**: 2 $\to$ 5 $\to$ 10 $\to$ 20 VUs (tập trung đo điểm gãy latency).

### B4: Cart Operations (`GET /api/cart` & `POST /api/cart/items`)
- **Mục tiêu**: Đánh giá năng lực xử lý giỏ hàng người dùng (read/write session data).
- **Cơ chế**: Sử dụng pre-authenticated token được sinh ở giai đoạn `setup()`, loại trừ hoàn toàn chi phí BCrypt trong vòng lặp kiểm thử.

### B5: Order Listing & N+1 Query Profiling (`GET /api/orders`)
- **Mục tiêu**: Đo lường độ trễ và số lượng câu lệnh SQL sinh ra do quan hệ Hibernate LAZY mapping trên `Order` $\to$ `OrderItem`.
- **Cơ chế xác thực**: Sử dụng tài khoản `EMPLOYEE` (`huong.employee@byteme.example`) để truy vấn toàn bộ danh sách đơn hàng.
- **Chỉ số giám sát**: Delta của biến trạng thái MySQL `SHOW GLOBAL STATUS LIKE 'Questions'`.

### B6: Checkout Contention & Deadlock Profiling (`POST /api/orders`)
- **Mục tiêu**: Đo lường thông lượng giao dịch ghi, kiểm tra tỷ lệ xung đột khóa ngoại (Foreign Key lock upgrade), trừ kho song song và tỷ lệ deadlock (MySQL Error 1213).
- **Dữ liệu**: Mỗi VU nạp món vào giỏ hàng và gọi `POST /api/orders` với kiểu `DINE_IN`.

### B7: Realistic Mixed Workload
- **Mục tiêu**: Mô phỏng mô hình truy cập thực tế của khách hàng tại nhà hàng:
  - 60% Đọc thực đơn (`GET /api/foods`)
  - 15% Tìm kiếm món ăn (`GET /api/foods/search`)
  - 10% Thao tác giỏ hàng (`GET /api/cart` / `POST /api/cart/items`)
  - 10% Lịch sử đơn hàng (`GET /api/orders`)
  - 5% Đăng nhập (`POST /api/auth/token`)

---

## 4. Chu kỳ kiểm thử & quy trình reset trạng thái

Mỗi kịch bản kiểm thử tuân theo chu kỳ 4 bước nghiêm ngặt:

```
[1. Deterministic DB Reset] -> [2. Warm-up Phase] -> [3. Measurement Window] -> [4. Metric Extraction & Audit]
```

1. **Deterministic Reset**:
   Gọi `scripts/reset-db.sql` qua MySQL client:
   - Xóa dữ liệu 7 bảng theo thứ tự Reverse-FK trong transaction DML nguyên tử.
   - Nạp lại 100% dữ liệu mẫu D0 chuẩn từ `seed.sql`.
   - Xác minh 7 bất biến số lượng bản ghi và 8 bất biến tổng tiền đơn hàng.
2. **Warm-up**:
   Trước các bài test đo lường chính thức, k6 thực hiện ramp-up ngắn (5 đến 10s) để JIT Compiler (Tier 4 C2 Compiler) biên dịch mã bytecode sang native machine code và đưa các pool (HikariCP, Tomcat threads) vào trạng thái active.
3. **Measurement Window**:
   Thu thập chi tiết qua engine của k6 (`--summary-export`) ghi nhận toàn bộ histogram độ trễ (avg, p50, p90, p95, p99, max), throughput (req/s), và tỷ lệ lỗi (`http_req_failed`).
4. **Metric Extraction & Audit**:
   Lưu trữ kết quả thô dạng JSON và text trong `target/benchmarks/`.

---

## 5. Hướng dẫn Tái lập (Step-by-Step Reproduction)

### 5.1. Tái lập trên Môi trường Cục bộ (Local Windows)

1. **Khởi động Database**:
   ```bash
   docker run -d --name byteme-bench-mysql -p 3306:3306 -e MYSQL_ROOT_PASSWORD=root-only -e MYSQL_DATABASE=starter -e MYSQL_USER=starter -e MYSQL_PASSWORD=local-development-only mysql:8.4
   ```
2. **Nạp Schema và Seed**:
   ```bash
   docker exec -i byteme-bench-mysql mysql -ustarter -plocal-development-only starter < Phase-2-Restaurant-Ordering-System-Project/src/main/resources/db/schema.sql
   docker exec -i byteme-bench-mysql mysql -ustarter -plocal-development-only starter < Phase-2-Restaurant-Ordering-System-Project/src/main/resources/db/seed.sql
   ```
3. **Biên dịch và Chạy Backend**:
   ```bash
   cd Phase-2-Restaurant-Ordering-System-Project
   ./mvnw clean package -DskipTests
   
   set DB_URL=jdbc:mysql://localhost:3306/starter?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC
   set DB_USERNAME=starter
   set DB_PASSWORD=local-development-only
   set AUTH_JWT_PRIVATE_KEY_FILE=../tools/keys/private.pem
   set AUTH_JWT_PUBLIC_KEY_FILE=../tools/keys/public.pem
   set AUTH_LOGIN_EMAIL_LIMIT=1000000
   set AUTH_LOGIN_IP_LIMIT=1000000
   set SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=50
   set SERVER_TOMCAT_THREADS_MAX=200
   
   java -Xms1g -Xmx2g -jar target/application.jar
   ```
4. **Thực thi Toàn bộ Benchmark Suite**:
   ```bash
   python scripts/run-benchmarks.py
   ```

### 5.2. Tái lập trên Kaggle Cloud Notebook

1. Tạo Kaggle Notebook mới với môi trường **CPU**, đính kèm Dataset chứa `application.jar`, `schema.sql`, `seed.sql`.
2. Mở file `kaggle/script/byteme_kaggle_benchmark.ipynb`.
3. Chạy tuần tự các Cells để tự động cài đặt Java 21, MySQL 8, k6 và thực thi benchmark theo yêu cầu.
