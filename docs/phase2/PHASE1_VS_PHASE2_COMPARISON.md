# So sánh thực nghiệm Pha 1 vs Pha 2: Hệ thống ByteMe

**Tài liệu đối chứng hiệu năng và tính đúng đắn dựa trên bằng chứng đo đạc thực tế**

> [!IMPORTANT]
> **Phân tách rạch ròi trạng thái thực thi theo môi trường:**
> - **Môi trường Cục bộ (Local Windows + MySQL 8.4 Docker `byteme-bench-mysql` + k6 v0.56.0):** **ĐÃ HOÀN TẤT (`DONE`)** cho cả Pha 1 và Pha 2.
> - **Môi trường Đám mây (Kaggle CPU 4 vCPU `AMD EPYC 7B12` / ~31.3 GiB RAM, Ubuntu 24.04.5, MySQL 8.0.46):** **ĐÃ HOÀN TẤT (`DONE`)** cho cả Pha 1 và Pha 2 qua lần chạy đối chứng tuần tự trên Kaggle Kernel `tungbeng/byteme-phase-2-benchmark` (Version 1, `KernelWorkerStatus.COMPLETE`). Kết quả gốc và biểu đồ nằm tại [`kaggle/results/phase2-final-kaggle/`](../../kaggle/results/phase2-final-kaggle/README.md) (tách biệt với bản baseline lịch sử Pha 1 tại [`kaggle/results/phase1-baseline/`](../../kaggle/results/phase1-baseline/README.md)).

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

## 5. Kết quả thực nghiệm trên Kaggle Cloud CPU (`DONE`)

Bên cạnh môi trường cục bộ, cả hai bản build **`application-phase1.jar`** (`SHA-256: 14ee56eadd1b0dcfb799ae2468d97618fb5184800c61f60097096093ba7141d3`, từ tag `p1-frozen-for-phase2`) và **`application-phase2.jar`** (`SHA-256: 2ac410953e9cde7c0236d9a14b28edb6cdd29abed64929582e19c05ba40993c0`, đóng gói tại commit `155f97146565fff4924b51867ef90eae44804065`) đã được chạy đối chứng tuần tự trên cùng một máy ảo **Kaggle Cloud CPU** (`tungbeng/byteme-phase-2-benchmark`, Version 1, dataset riêng tư `tungbeng/byteme-phase2-benchmark-dataset`). Các đợt hoàn thiện mã nguồn sau đó tại commit `c3f7ec2e57f54ca4a20cd257880e8c38845d635d` (JAR kiểm thử cục bộ `64942E26230A88CA046AB72A88A23048D522C717B3FD9726F2EAEC948F5A4661`) và đợt làm sạch hiện tại không chạy lại trên Kaggle:

- **Phần cứng và Phần mềm (`kaggle_environment_manifest.json`):** `4 vCPU AMD EPYC 7B12`, `32,869,296 kB` RAM (xấp xỉ `31.35 GiB`), `Ubuntu 24.04.5 LTS` (`Linux-6.18.55+-x86_64`), `OpenJDK 21.0.13.1` (`-Xms2g -Xmx6g`), `MySQL 8.0.46`, `k6 v0.56.0` (bật đủ `--summary-trend-stats` có `p(99)`), biến môi trường HikariCP max `50`, Tomcat max `200`, BCrypt cost `10`.
- **Khác biệt có kiểm soát của `b4_cart.js` trên Kaggle:** Để đo thuần hiệu năng tranh chấp khóa giỏ hàng mà không nhiễu bởi món `12` (`INACTIVE`), `b4_cart.js` trong gói dataset Kaggle đã cố định danh sách `17` món `ACTIVE` cho cả Pha 1 và Pha 2 (`0%` lỗi giả từ món `INACTIVE`). Vì vậy tỷ lệ lỗi `B4` trên Kaggle phản ánh thuần lỗi cạnh tranh thật (so với tỷ lệ `2.78%` có chủ đích của bản local cũ).

### 5.1. Bảng đối chiếu Kaggle Cloud (`B0` đến `B7`)

| Kịch bản | Pha 1 RPS | Pha 2 RPS | Pha 1 P50 (ms) | Pha 2 P50 (ms) | Pha 1 P95 (ms) | Pha 2 P95 (ms) | Pha 1 P99 (ms) | Pha 2 P99 (ms) | Pha 1 Fail % | Pha 2 Fail % | Nhận xét thực nghiệm Kaggle |
| :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :--- |
| **B0** Historical Loop | 138.52 | **138.30** | 578.31 | 653.85 | 6,235.48 | **6,186.77** | 7,672.54 | 7,592.77 | 0.00% | **0.00%** | 500 VUs, 25% BCrypt trên 4 vCPU; cả 2 vượt `p95<500ms` (exit `99`) |
| **B1** Menu Read | 1,488.72 | **1,407.51** | 18.28 | 21.44 | 102.24 | **113.55** | 159.91 | 192.71 | 0.00% | **0.00%** | 300 VUs; cả 2 vượt nhẹ qua ngưỡng `100ms` (exit `99`), 0 lỗi |
| **B2** Search Read | 1,448.72 | **1,420.40** | 6.84 | 7.01 | 45.71 | **49.91** | 70.51 | 73.33 | 0.00% | **0.00%** | Đạt toàn bộ ngưỡng (`p95 < 150ms`, exit `0`) |
| **B3** Auth Token | 29.33 | **29.28** | 147.22 | 146.74 | 421.03 | **421.71** | 460.96 | 474.88 | 0.00% | **0.00%** | Trần CPU cứng của BCrypt cost=10 trên 4 vCPU (exit `0`) |
| **B4** Cart Ops | 625.71 | **274.23** | 20.17 | 54.09 | 55.02 | **397.10** | 74.03 | 470.90 | 0.01% | **0.00%** | P1 gặp **3 lỗi `Duplicate entry`** `uq_cart_items_cart_food`; P2 **0 lỗi (`checks 100%`)**, đánh đổi P95 > 300ms (exit `99`) vì 100 VUs xếp hàng trên 3 khóa `users` |
| **B5** Order List | 626.73 | **657.11** | 11.19 | **9.92** | 67.65 | **54.58** | 94.66 | **83.23** | 0.00% | **0.00%** | **Cải thiện đồng loạt**: +4.8% RPS, -19.3% P95, -12.1% P99; giảm SQL N+1 `7 -> 3` |
| **B6** Checkout Race | 154.69 | **118.24** | 10.75 | 25.48 | 28.14 | **70.94** | 34.95 | 89.97 | 47.89% | **47.18%** | P1 phát sinh **7 lỗi HTTP `5xx`** (khóa lạc quan Hibernate trên `CartItem` chưa ánh xạ) và **bán lố +8 suất**; P2 **0 `5xx`**, **0 `EMPTY_CART`**, bảo toàn kho 100% |
| **B7** Mixed Workload | 514.91 | **504.10** | 55.30 | 57.73 | 347.55 | **424.33** | 1,708.81 | **1,632.43** | 0.00% | **0.00%** | Đạt toàn bộ ngưỡng k6 (`checks 100%`, exit `0`, 45,510 reqs) |

![Biểu đồ RPS Kaggle CPU](../../kaggle/results/phase2-final-kaggle/rps_comparison.png)

![Biểu đồ P95 và P99 Kaggle CPU](../../kaggle/results/phase2-final-kaggle/p95_p99_latency_comparison.png)

### 5.2. Bằng chứng thực nghiệm `N+1` (`B5`) và bất biến tồn kho (`B6`) trên Kaggle

![B5 SQL Count và B6 Status Breakdown trên Kaggle CPU](../../kaggle/results/phase2-final-kaggle/b6_status_and_b5_sql.png)

1. **`B5` N+1 SQL và Pagination Audit (20 warm reqs, 5 đơn hàng trên MySQL 8.0.46):**
   - **Net `Com_select`/req:** giảm từ `7.0` (Pha 1) xuống **`3.0`** (Pha 2, cố định $O(1)$, giảm **57.1%**).
   - **Net `Questions`/req:** giảm từ `12.0` xuống **`8.0`** (-33.3%).
   - **Pagination Audit (`b5_pagination_audit`):** 5/5 tiêu chí đạt (`emp_total_elements_eq_5=true`, `emp_disjoint_pages` `[1008, 1001]` và `[1002, 1003]`, đúng `createdAt DESC`, đúng quyền sở hữu `userId=4`, đầy đủ `items`).
2. **`B6` Checkout Conservation Audit (20 VUs, 40s, 3 user, 5 món `14..18` tổng tồn 275):**
   - **Pha 1 (`inventory_conserved: false`):** `133` `201 Created` (`3.283/s`), `2,972` `409`, `2` `400 EMPTY_CART`, **`7` phản hồi HTTP `5xx`** (`checks = 99.77%`), `Innodb_row_lock` = `453 waits / 5,404 ms`. Khác với 1 lỗi MySQL Deadlock `1213` ở lần đo Local `B6`, đối chiếu `server_phase1.log` trên Kaggle xác nhận 7 phản hồi `5xx` này là `ObjectOptimisticLockingFailureException` (`StaleObjectStateException` trên `CartItem` khi các luồng xóa giỏ đồng thời, được `b6_checkout.js` đếm chung vào biến `checkout_deadlocks` cho mọi `status >= 500`). Tổng `tồn cuối + đã bán` của 5 món `14..18` đạt **`283`** so với tồn ban đầu `275` (**bán lố `+8` suất**: món 15 `0+32=32/30`, món 16 `22+24=46/45`, món 17 `41+33=74/70`, món 18 `30+21=51/50`).
   - **Pha 2 (`inventory_conserved: true`):** **`133` `201 Created` (`3.278/s`, giữ nguyên sản lượng đơn hợp lệ)**, `2,251` `409`, **`0` `400 EMPTY_CART`**, **`0` `5xx`** (`checks = 100.00%`, `4,768/4,768`), `total_orders = 141` (`8+133`), `neg_stock_count = 0`, bảo toàn chính xác cả 5 món (`14: 55+25=80`, `15: 0+30=30`, `16: 13+32=45`, `17: 49+21=70`, `18: 23+27=50`). Chi phí tuần tự hóa phản ánh minh bạch qua `Innodb_row_lock` = `3,290 waits / 83,442 ms` và `server_phase2.log` sạch lỗi nghiệp vụ hoặc deadlock.

*(Lưu ý ngưỡng k6 trên Kaggle: `KernelWorkerStatus.COMPLETE` xác nhận quy trình benchmark thực thi hoàn chỉnh không lỗi hạ tầng, không đồng nghĩa mọi kịch bản đều vượt qua ngưỡng độ trễ; trên 4 vCPU dùng chung, `B0`, `B1` và `B4` trả `k6_exit_code = 99` vì `p(95)` vượt ngưỡng thiết lập trong script k6.)*

Chi tiết đầy đủ và toàn bộ số liệu gốc xem tại [`kaggle/results/phase2-final-kaggle/README.md`](../../kaggle/results/phase2-final-kaggle/README.md) và [`kaggle/results/phase2-final-kaggle/kaggle_benchmark_summary.json`](../../kaggle/results/phase2-final-kaggle/kaggle_benchmark_summary.json).
