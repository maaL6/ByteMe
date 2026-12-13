# So sánh thực nghiệm Pha 1 vs Pha 2: Hệ thống ByteMe

**Tài liệu đối chứng hiệu năng và tính đúng đắn dựa trên bằng chứng đo đạc thực tế**

> [!IMPORTANT]
> **Phân tách rạch ròi trạng thái thực thi theo môi trường:**
> - **Môi trường Cục bộ (Local Windows + MySQL 8.4 Docker `byteme-bench-mysql` + k6 v0.56.0):** **ĐÃ HOÀN TẤT (`DONE`)** cho cả Pha 1 và Pha 2.
> - **Kaggle CPU** dùng số liệu từ [đối chứng Kaggle ngày 09/12/2026](../../kaggle/results/phase2-final-kaggle/README.md). Cả hai pha chạy trên cùng máy Intel Xeon. [Baseline lịch sử Pha 1](../../kaggle/results/phase1-baseline/README.md) được lưu riêng. Các mục 1–4 dưới đây mô tả phép đo local.

---

## 1. Bối cảnh đối chứng và nguyên tắc so sánh

Cả hai đợt đo Pha 1 (baseline commit `510f6415...`, tag `p1-frozen-for-phase2`) và Pha 2 (nhánh `TungBeng`) trên máy cục bộ đều dùng chung:
- **CSDL:** MySQL 8.4.13 container `byteme-bench-mysql`, nạp lại trạng thái chuẩn bằng `scripts/reset-db.sql` trước các kịch bản ghi.
- **JVM & Runtime:** Java 21, `-Xms1g -Xmx2g`, Spring Boot 3.5.16, HikariCP `maximum-pool-size = 50`, Tomcat `threads.max = 200`, `open-in-view: false`.
- **Công cụ & Kịch bản k6:** 8 kịch bản `B0` đến `B7` trong `kaggle/script/benchmarks/` chạy qua `scripts/run-benchmarks.py`.
- **Ghi chú phạm vi bản build của bộ số liệu `benchmarks-local/all_results.json`:** Số liệu `B0` đến `B7` dưới đây được đo trên bản Pha 2 sau các cổng G2/G3 (chốt giao thức đồng thời, Two-Stage Fetch và `CorrelationIdFilter`). Các chỉnh sửa hoàn thiện sau kiểm toán cuối (`CS-01`..`CS-06`: `findByIdForUpdate`/`saveChanges` ở đường quản trị món ăn của Admin và nhánh chẩn đoán `updated == 0` trong `reserveStock`, `OrderDto.withTransition`, `Phase1BaselineValidator`, chuẩn hóa log/thông điệp `GlobalErrors`) không thay đổi hot path đặt hàng thành công, giỏ hàng hay `GET /api/orders`.
- **Ghi chú cách đọc cột `P99 / Max`:** Trong đầu ra mặc định của `k6 --summary-export`, trường `p(99)` không được xuất mặc định nên `scripts/run-benchmarks.py` lấy `max` khi thiếu `p(99)`. Vì vậy ở bảng Pha 2, giá trị `P99/Max` tương ứng giá trị `max_ms` trong `all_results.json` (khác với bảng Pha 1 vốn trích xuất thêm phân vị `p99` nếu có hoặc từ log). Số liệu gốc đầy đủ nằm tại [`docs/phase2/benchmarks-local/all_results.json`](benchmarks-local/all_results.json).

---

## 2. Bảng đối chiếu hiệu năng Local (`B0` đến `B7`)

| Kịch bản | Pha 1 RPS | Pha 2 RPS | Pha 1 P50 (ms) | Pha 2 P50 (ms) | Pha 1 P95 (ms) | Pha 2 P95 (ms) | Pha 1 P99/Max (ms) | Pha 2 Max (ms) | Pha 1 Fail % | Pha 2 Fail % | Nhận xét kỹ thuật |
| :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :--- |
| **B0** Historical Loop | 689.81 | **665.98** | 236.50 | **223.55** | 642.55 | **710.93** | 1,393.08 | 1,877.79 | 0.00% | **0.00%** | Nghẽn BCrypt 25% traffic ở 500 VUs (cả 2 pha cùng vượt ngưỡng 500ms) |
| **B1** Menu Read (`GET /foods`) | 2,168.96 | **1,984.77** | 10.16 | **14.15** | 32.99 | **52.71** | 129.40 | 184.03 | 0.00% | **0.00%** | Đạt xa ngưỡng `p95 < 200ms`; chênh nhẹ do nhiễu CPU host & `CorrelationIdFilter` |
| **B2** Search (`GET /foods/search`) | 1,629.59 | **1,607.73** | 7.28 | **7.79** | 14.76 | **17.10** | 52.50 | 51.18 | 0.00% | **0.00%** | Ổn định, `P95 = 17.10ms`, đạt mọi ngưỡng |
| **B3** Auth (`POST /auth/token`) | 63.50 | **62.51** | 62.28 | **64.11** | 70.42 | **72.06** | 93.81 | 110.08 | 0.00% | **0.00%** | Giới hạn cứng CPU BCrypt cost=10 (giữ nguyên cho bảo mật) |
| **B4** Cart Ops (`GET`/`POST`) | 766.86 | **558.30** | 8.93 | **10.49** | 18.29 | **133.51** | 144.97 | 262.68 | 2.75% | **2.78%** | **Đánh đổi chủ đích (`OD-03`)**: tuần tự hóa 100 VUs trên 3 user (xem Mục 4.1) |
| **B5** Order List (`GET /orders`) | 740.19 | **744.58** | 11.52 | **11.10** | 17.40 | **16.75** | 59.25 | 61.52 | 0.00% | **0.00%** | Giảm SQL N+1 từ 16 xuống 3 `Com_select` (xem Mục 3) |
| **B6** Checkout (`POST /orders`) | 165.76 | **157.20** | 7.90 | **10.66** | 12.86 | **17.15** | 393.96 | 125.70 | 47.55% | **47.78%** | Pha 1: 1 Deadlock 500 + 3,174 `400`; Pha 2: **0 `5xx`**, **2,986 `409`**, **32 `400`** |
| **B7** Mixed Workload | 1,346.54 | **1,256.27** | 11.63 | **15.60** | 66.34 | **80.95** | 237.94 | 470.34 | 0.00% | **0.00%** | Đạt toàn bộ ngưỡng (`p95 = 80.95ms`, `fail = 0%`, 113,340 reqs) |

---

## 3. Đối chiếu truy vấn N+1 (`B5`) và toàn vẹn thanh toán (`B6`)

### 3.1. Loại bỏ N+1 Query trên `GET /api/orders`
Thử nghiệm đo trực tiếp trên `byteme-bench-mysql` với `GET /api/orders?page=0&size=20` (50 request warm, trả về 5 đơn hàng):

| Chỉ số MySQL | Pha 1 (Lazy Load `Order.items`) | Pha 2 (Two-Stage Fetching) | Mức cải thiện |
| :--- | :---: | :---: | :--- |
| **MySQL `Questions` / request** | **16.00** | **8.00** (Net) | Giảm **50%** tổng câu lệnh giao thức/DB |
| **Net `Com_select` / request** | 7+ (tăng $O(N)$ theo số đơn/trang) | **3.00** ($O(1)$ cố định) | Loại bỏ $N$ truy vấn `order_items` |
| **Cảnh báo `HHH000104`** | Không dùng `JOIN FETCH` | **0 cảnh báo** | Không phân trang trên RAM |

Lưu ý: Trên dữ liệu seed chỉ có 5 đơn nên độ trễ HTTP tổng thể của `B5` gần tương đương (`17.40ms` $\to$ `16.75ms`), nhưng việc triệt tiêu tăng trưởng $O(N)$ theo kích thước trang bảo đảm khi trang có 50 đến 100 đơn thì số câu SQL vẫn giữ nguyên ở **3**.

### 3.2. Tranh chấp Checkout (`B6`): lỗi HTTP `5xx` và bảo toàn tồn kho
Trong `b6_checkout.js` (20 VUs trong 40s, sử dụng 3 khách hàng `an`, `binh`, `chi` đặt ngẫu nhiên 5 món `14..18` có tổng tồn ban đầu `80 + 30 + 45 + 70 + 50 = 275` suất):

| Chỉ số `B6` | Pha 1 Baseline | Pha 2 (Suite `all_results.json`) | Pha 2 (B6 Conservation Run sau `reset-db.sql`) |
| :--- | :---: | :---: | :---: |
| **Tổng HTTP requests** | 6,677 | 6,317 | 6,325 |
| **Đơn tạo thành công (`201 Created`)** | 162 | 139 | **166** |
| **Từ chối hết hàng (`409 Conflict`)** | Không rõ tách biệt | **2,986** | **2,992** |
| **Từ chối giỏ rỗng (`400 EMPTY_CART`)** | 3,174 | **32** | **3** |
| **Lỗi Deadlock / Server Error (`5xx`)** | **1 (InnoDB Deadlock 1213)** | **0 (`checks = 100.00%`)** | **0 (`checks = 100.00%`)** |
| **Kiểm toán DB sau chạy** | Không khóa tuần tự | Không áp dụng | `total_orders = 174` (`8+166`), `neg_stock_count = 0` |

Kiểm toán tồn kho chi tiết trên 5 món mục tiêu sau đợt B6 Conservation Run chứng minh bảo toàn 100%:
- Món `14`: `45` (tồn) + `35` (đã bán) = `80`
- Món `15`: `0` (tồn) + `30` (đã bán) = `30`
- Món `16`: `7` (tồn) + `38` (đã bán) = `45`
- Món `17`: `35` (tồn) + `35` (đã bán) = `70`
- Món `18`: `17` (tồn) + `33` (đã bán) = `50`

Đặc biệt, ở Pha 1 có **3,174 lỗi `400 EMPTY_CART`** vì các VU dùng chung 3 tài khoản khách tranh chấp giỏ hàng không có khóa tuần tự, dẫn đến một luồng vừa dọn giỏ thì luồng khác checkout trúng giỏ rỗng. Ở Pha 2, nhờ Lock Anchor `users` (`OD-03`), mỗi cặp `addToCart -> checkout` của một tài khoản được tuần tự hóa sạch sẽ: chỉ còn **3** đến **32** trường hợp `EMPTY_CART` khi hai VU trùng tài khoản đan xen nhau, còn lại chuyển sang kiểm tra tồn kho nguyên tử và nhận `409 INSUFFICIENT_STOCK` sau khi hết hàng.

---

## 4. Phân tích đánh đổi kiến trúc (Engineering Trade-Offs)

### 4.1. Độ trễ `B4` Cart (`P95: 18.29ms -> 133.51ms`) và Tỷ lệ lỗi `2.78%`
Đây là sự đánh đổi quan trọng và minh bạch nhất của Pha 2:
1. **Vì sao `B4` P95 tăng từ `18.29ms` lên `133.51ms` và RPS giảm từ `766.86` xuống `558.30`?**
   Trong [`b4_cart.js`](../../kaggle/script/benchmarks/b4_cart.js), kịch bản mở tối đa **100 VUs** nhưng chỉ xoay vòng trên **3 tài khoản khách hàng** (`an`, `binh`, `chi`), tức trung bình ~33 VUs đồng thời đập vào **cùng 1 tài khoản**.
   - Ở Pha 1, `CartService.addToCart` không khóa bản ghi người dùng, chạy song song tự do nên độ trễ thấp (`18.29ms`), nhưng trả giá bằng **lost update nghiêm trọng** (`C10`: 5 luồng `+1` từ `1` chỉ ra `2` thay vì `6`) và nguy cơ đụng khóa duy nhất `uq_carts_user` khi tạo giỏ lần đầu.
   - Ở Pha 2, `OD-03` sử dụng `UserRepository.lockIdForUpdate(userId)` khóa dòng `users` làm SQL đầu tiên trong giao dịch ghi giỏ hàng. Khi ~33 VUs cùng sửa giỏ của một tài khoản cùng lúc, các request phải **xếp hàng tuần tự** trên khóa dòng `users` đó, làm P95 tăng lên `133.51ms` (vẫn nằm dưới ngưỡng `p(95) < 300ms` của `b4_cart.js`).
   - Lưu ý: Trên thực tế sản phẩm với hàng trăm khách hàng khác nhau (`userId` phân tán), các giao dịch khóa trên các dòng `users` khác nhau nên **không tranh chấp chéo lẫn nhau**.
2. **Vì sao `B4` có tỷ lệ `http_req_failed = 2.78%` (936 / 33,627)?**
   Phân tích trực tiếp mã nguồn [`b4_cart.js`](../../kaggle/script/benchmarks/b4_cart.js#L47-L59) và `seed.sql` xác nhận nguyên nhân nằm ở **dữ liệu kịch bản test, không phải lỗi concurrency**:
   - 50% số iteration gọi `POST /api/cart/items` với `const foodId = Math.floor(Math.random() * 18) + 1;`.
   - Trong `seed.sql`, món ăn ID **`12` (`Bánh flan`)** có trạng thái **`INACTIVE`** (`Đã ngừng bán`).
   - Theo đúng quy tắc nghiệp vụ `FoodService.getAvailableFood()`, thêm món `INACTIVE` vào giỏ bị từ chối với HTTP `409 FOOD_UNAVAILABLE` (mà k6 tính là `http_req_failed`).
   - Xác suất kỳ vọng lý thuyết là $0.50 \times \frac{1}{18} = 2.778\%$, khớp sát với thực đo **2.78%** (936 / 33,627 trong Pha 2; 2.75% trong Pha 1).

### 4.2. Giới hạn CPU của `B3` Auth & `B0` Historical (`BCrypt cost=10`)
- Tại `B3` (`POST /api/auth/token`), thông lượng đạt `62.51 RPS` (`P50 = 64.11ms`) ở Pha 2 so với `63.50 RPS` (`P50 = 62.28ms`) ở Pha 1.
- Mức trần ~62 đến 64 RPS là giới hạn vật lý của phép băm **BCrypt cost factor = 10** ($2^{10}$ vòng Blowfish) trên CPU thực nghiệm. Dự án **chủ ý không hạ cost factor của BCrypt** hay bỏ xác thực để làm đẹp con số `B0`/`B3`, tuân thủ nguyên tắc bảo mật mật khẩu của Pha 1.

### 4.3. Đánh giá `IMP-14` (Cấu hình HikariCP và Tomcat trong thực nghiệm)
Trong `application.yml`, ứng dụng giữ nguyên cấu hình mặc định của Spring Boot (HikariCP `maximum-pool-size = 10`, Tomcat `threads.max = 200`); riêng khi chạy 8 kịch bản benchmark đối chứng từ `B0` đến `B7` (lên tới 300 VUs ở `B1`, 500 VUs ở `B0`), biến môi trường `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=50` được thiết lập cho cả hai pha và ghi nhận **0 `ConnectionTimeout`**, **0 lỗi `5xx`** do cạn kiệt kết nối. Theo đúng chính sách bằng chứng của `ADR-004`, không thực hiện điều chỉnh tham số pool hay thread trong cấu hình ứng dụng khi chưa có dấu hiệu nghẽn thực tế.

---

## 5. Đối chứng Kaggle CPU ngày 09/12/2026

Máy đo có 4 vCPU Intel Xeon 2.20 GHz, 31.35 GiB RAM, Ubuntu 24.04.5, MySQL 8.0.46 và OpenJDK 21.0.13.1. Hai pha cùng dùng k6 v0.56.0, JVM `-Xms2g -Xmx6g`, tối đa 50 kết nối HikariCP và 200 luồng Tomcat. [Manifest](../../kaggle/results/phase2-final-kaggle/kaggle_environment_manifest.json) ghi mã băm hai JAR.

### 5.1. Thông lượng và độ trễ

Mỗi ô ghi **Pha 1 → Pha 2** theo [JSON gốc](../../kaggle/results/phase2-final-kaggle/kaggle_benchmark_summary.json). Mã thoát 99 cho biết có ngưỡng k6 bị vượt. B3 chỉ đặt ngưỡng tỷ lệ lỗi. B6 không có ngưỡng.

| Kịch bản | RPS | P50 (ms) | P95 (ms) | P99 (ms) | HTTP lỗi (%) | Mã thoát k6 |
|---|---:|---:|---:|---:|---:|---:|
| B0 · Tải lịch sử | 99.50 → 98.08 | 1058.56 → 1036.36 | 8677.39 → 9075.08 | 10551.75 → 10619.13 | 0.00 → 0.00 | 99 → 99 |
| B1 · Thực đơn | 1110.98 → 897.96 | 39.01 → 56.99 | 168.27 → 229.24 | 295.30 → 391.74 | 0.00 → 0.00 | 99 → 99 |
| B2 · Tìm kiếm | 1175.53 → 1062.41 | 14.44 → 18.58 | 86.64 → 114.20 | 118.40 → 152.43 | 0.00 → 0.00 | 0 → 0 |
| B3 · Đăng nhập | 21.80 → 21.72 | 221.38 → 218.44 | 597.80 → 610.18 | 640.76 → 672.23 | 0.00 → 0.00 | 0 → 0 |
| B4 · Giỏ hàng | 479.64 → 188.47 | 38.77 → 108.30 | 102.84 → 623.75 | 137.76 → 738.10 | 0.0035 → 0.0000 | 0 → 99 |
| B5 · Danh sách đơn | 487.34 → 515.56 | 24.04 → 20.99 | 118.22 → 101.16 | 150.18 → 131.41 | 0.00 → 0.00 | 0 → 0 |
| B6 · Đặt đơn | 142.90 → 99.66 | 16.05 → 39.59 | 37.54 → 99.16 | 49.41 → 125.57 | 46.85 → 46.09 | 0 → 0 |
| B7 · Tải hỗn hợp | 382.03 → 369.60 | 83.51 → 84.06 | 486.48 → 715.81 | 2607.03 → 2312.39 | 0.00 → 0.00 | 99 → 0 |

![So sánh RPS và P95](../../kaggle/results/phase2-final-kaggle/kaggle_rps_p95_comparison.png)

B0 và B1 vượt ngưỡng P95 ở cả hai pha. B2 vẫn đạt ngưỡng dù P95 tăng. B7 có P95 cao hơn nhưng P99 giảm xuống dưới 2,500 ms nên Pha 2 đạt ngưỡng.

### 5.2. Đánh đổi giữa tốc độ và tính đúng đắn

- **B4** dùng 17 món đang bán và tối đa 100 VU trên 3 tài khoản. Pha 1 có 1 lần thêm món không trả 200. Pha 2 không có request lỗi nhưng RPS giảm 60.7% và P95 vượt ngưỡng 300 ms. Khóa theo tài khoản khiến các giao dịch ghi cùng giỏ phải chờ nhau. Kịch bản chỉ kiểm tra HTTP status, chưa đối soát số lượng cuối giỏ.
- **B5** giảm từ 7 xuống 3 SELECT/request và từ 12 xuống 8 `Questions`/request trong phép đo 20 request trả về 5 đơn mỗi lần. Cả hai pha đạt 5/5 kiểm tra phân trang. RPS tăng 5.8%, P95 giảm 14.4%.
- **B6** giảm từ 186 xuống 156 đơn thành công trong kịch bản 40 giây. Số lần chờ khóa dòng tăng từ 519 lên 3,181, tổng thời gian chờ tăng từ 7,961 lên 103,378 ms. Pha 1 có 22 phản hồi 5xx khi đặt đơn và lệch 11 suất. Pha 2 có 0 phản hồi 5xx và đối soát đúng 275 suất. Số phản hồi 400 tăng từ 4 lên 15, còn 409 giảm từ 2,666 xuống 1,841. Script không tách mã lỗi nghiệp vụ.

![Số SELECT và phản hồi đặt đơn](../../kaggle/results/phase2-final-kaggle/kaggle_b5_b6_correctness.png)

Đọc hai nhãn `400 EMPTY_CART` và `5xx Deadlock` trong hình gốc theo nhóm HTTP 400 và 5xx. Biểu đồ không xác nhận nguyên nhân lỗi.

Xem [đối soát từng món, số lượt đặt đơn và giới hạn phép đo](../../kaggle/results/phase2-final-kaggle/README.md).
