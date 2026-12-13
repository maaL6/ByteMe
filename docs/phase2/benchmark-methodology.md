# ByteMe Phase 2: Benchmark Methodology & Performance Evaluation Standard

## 1. Mục đích và Phạm vi

Tài liệu mô tả cách đo baseline Pha 1 và đối chứng hai pha. Phần Kaggle căn cứ vào [lần chạy ngày 09/12/2026](../../kaggle/results/phase2-final-kaggle/README.md). So sánh hai JAR trong cùng lần chạy để giữ cố định môi trường.

Mọi thử nghiệm phải tuân thủ nghiêm ngặt nguyên tắc:
1. **Zero Production Modification**: Không chỉnh sửa mã nguồn nghiệp vụ `src/main/java` hoặc schema gốc để "tối ưu trước".
2. **Deterministic Reset**: Trạng thái cơ sở dữ liệu phải được đưa về đúng snapshot D0 chuẩn thông qua `scripts/reset-db.sql` trước và giữa các kịch bản kiểm thử ghi (write workloads).
3. **Phân tách rạch ròi giữa môi trường cục bộ (Local) và Kaggle Cloud**: Mọi số liệu đo đạc phải ghi rõ thông số phần cứng, hệ điều hành và cấu hình runtime tương ứng.

---

## 2. Kiến trúc hệ thống kiểm thử (System Under Test - SUT)

### 2.1. Thành phần trên máy local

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
| **Hệ điều hành** | Windows 11 Enterprise AMD64 | Ubuntu 24.04.5 LTS |
| **CPU Allocation** | Host CPU đa nhân vật lý | 4 vCPU Intel Xeon 2.20 GHz |
| **RAM Allocation** | 16 đến 32 GB Host RAM | 31.35 GiB |
| **MySQL Deployment** | Docker Desktop (Container `byteme-bench-mysql`) | MySQL 8.0.46 trên máy Kaggle |
| **Java Runtime** | Oracle JDK 21.0.10 LTS | OpenJDK 21.0.13.1 |
| **Cạnh tranh tài nguyên** | Phân tách tốt giữa Docker VM và tiến trình k6 | Cả 3 tiến trình (MySQL, JVM, k6) tranh chấp 4 vCPUs |

[Manifest Kaggle](../../kaggle/results/phase2-final-kaggle/kaggle_environment_manifest.json) ghi JVM `-Xms2g -Xmx6g`, HikariCP tối đa 50 kết nối, Tomcat tối đa 200 luồng và BCrypt cost 10. Notebook đặt giới hạn đăng nhập theo IP và email lên 1,000,000 lượt mỗi 900 giây. Độ trễ HTTP phản ánh cả tải trên máy dùng chung. Muốn kết luận về bão hòa CPU hoặc pool cần thêm số đo tài nguyên.

---

## 3. Ma trận kịch bản đo lường (Benchmark Suite Matrix: B0 đến B7)

Bộ công cụ kiểm thử được chuẩn hóa thành 8 kịch bản chuyên biệt:

### B0: Historical Compatible Baseline
- B0 lặp lại chuỗi thao tác của [bài đo Pha 1 lịch sử](../../kaggle/results/phase1-baseline/README.md). Số liệu đối chứng dùng B0 của cả hai JAR trong cùng phiên Kaggle.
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

### B3 · Đăng nhập (`POST /api/auth/token`)

B3 đo thông lượng và độ trễ toàn bộ yêu cầu đăng nhập với BCrypt cost 10. Script chỉ đặt ngưỡng tỷ lệ HTTP lỗi dưới 1%.
- **Tải trọng**: 2 $\to$ 5 $\to$ 10 $\to$ 20 VUs (tập trung đo điểm gãy latency).

### B4: Cart Operations (`GET /api/cart` & `POST /api/cart/items`)
- **Mục tiêu**: Đánh giá năng lực xử lý giỏ hàng người dùng (read/write session data).
- B4 trên Kaggle dùng tối đa 100 VU, 3 tài khoản và 17 món đang bán, loại món 12. Mỗi vòng chọn đọc giỏ hoặc thêm món với xác suất ngang nhau. Script kiểm tra HTTP status. Bộ local lịch sử có chọn cả món 12 nên cần đọc riêng tỷ lệ lỗi.

### B5: Order Listing & N+1 Query Profiling (`GET /api/orders`)
- **Mục tiêu**: Đo lường độ trễ và số lượng câu lệnh SQL sinh ra do quan hệ Hibernate LAZY mapping trên `Order` $\to$ `OrderItem`.
- **Cơ chế xác thực**: Sử dụng tài khoản `EMPLOYEE` (`huong.employee@byteme.example`) để truy vấn toàn bộ danh sách đơn hàng.
- Ngoài bài tải, notebook đo chênh lệch `Com_select` và `Questions` trên 20 request sau khi làm nóng và kiểm tra tổng số đơn, phân trang, thứ tự, quyền sở hữu và chi tiết món.

### B6 · Đặt đơn đồng thời (`POST /api/orders`)

[Kịch bản B6](../../kaggle/script/benchmarks/b6_checkout.js) tăng tải đến 20 VU trong bài đo 40 giây, dùng 3 tài khoản và 5 món (14–18). Mỗi vòng thêm món rồi đặt đơn `DINE_IN`. RPS và các phân vị HTTP bao gồm cả hai thao tác và đăng nhập ban đầu. Bộ đếm trạng thái chỉ xét bước đặt đơn.

- Script đếm theo HTTP status. `checkout_deadlocks` đếm mọi phản hồi từ 500 trở lên, `checkout_empty_cart_400` đếm mọi 400. Muốn xác định nguyên nhân cần mã lỗi nghiệp vụ hoặc log DB tương ứng.
- Script chấp nhận 201, 400 và 409 trong kiểm tra trạng thái. k6 vẫn tính 400 và 409 vào `http_req_failed`. B6 không đặt threshold.
- Đối chiếu số đơn mới với số phản hồi 201. Với mỗi món, so sánh tồn cuối cộng lượng bán trong đơn mới với tồn đầu. Ghi riêng số lần và tổng thời gian chờ khóa dòng InnoDB.

### B7: Realistic Mixed Workload
- **Mục tiêu**: Mô phỏng mô hình truy cập thực tế của khách hàng tại nhà hàng:
  - 60% Đọc thực đơn (`GET /api/foods`)
  - 15% Tìm kiếm món ăn (`GET /api/foods/search`)
  - 10% Thao tác giỏ hàng (`GET /api/cart` / `POST /api/cart/items`)
  - 10% Lịch sử đơn hàng (`GET /api/orders`)
  - 5% Đăng nhập (`POST /api/auth/token`)

---

## 4. Chu kỳ kiểm thử & quy trình reset trạng thái

### 4.1. Quy trình tham chiếu trên máy local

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

### 4.2. Quy trình trên Kaggle

[Notebook](../../kaggle/script/byteme_kaggle_benchmark.ipynb) chuẩn bị lại CSDL trước mỗi pha, chạy Pha 1 rồi Pha 2, ghi lịch sử Flyway của Pha 2 và đo SQL, phân trang trước bộ tải. Danh sách `SUITES` yêu cầu reset D0 trước B0, B4, B6 và B7. Các giai đoạn tăng, giảm tải của từng script nằm trong thời gian đo.

Đọc mã thoát k6 cùng ngưỡng trong từng script. B0, B1, B2, B4, B5 và B7 đặt ngưỡng độ trễ và tỷ lệ lỗi. B3 chỉ đặt ngưỡng tỷ lệ lỗi. B6 cần đối soát riêng. Kết quả lưu trong [thư mục đối chứng](../../kaggle/results/phase2-final-kaggle/README.md).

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

1. Theo [hướng dẫn đóng gói](../../kaggle/script/README.md), chuẩn bị cả `application-phase1.jar` và `application-phase2.jar`, các tệp SQL, kịch bản k6 và `SHA256SUMS.txt`.
2. Đính kèm dataset vào notebook Kaggle CPU và chạy tuần tự [các ô trong notebook](../../kaggle/script/byteme_kaggle_benchmark.ipynb).
3. Lưu manifest, JSON tổng hợp, CSV, biểu đồ và log của cả hai pha cùng nhau. Ghi ngày đo và đối chiếu SHA-256 trước khi tổng hợp báo cáo.
