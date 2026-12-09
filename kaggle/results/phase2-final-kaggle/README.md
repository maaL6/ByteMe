# Kết quả benchmark đối chứng Pha 1 và Pha 2 trên Kaggle CPU

Thư mục này lưu kết quả thực nghiệm đối chứng trực tiếp (paired benchmark) giữa bản Pha 1 đóng băng và bản Pha 2 tại mốc hoàn tất giao thức đồng thời và tối ưu truy vấn, thực thi tuần tự trên cùng một môi trường Kaggle Cloud CPU.

## 1. Thông tin thực thi và nguồn gốc artifact

- Kaggle Dataset (Private): `tungbeng/byteme-phase2-benchmark-dataset` (Version 1, 16 tệp gồm 15 artifact kiểm chứng checksum qua `SHA256SUMS.txt`).
- Kaggle Kernel Notebook (Private): `tungbeng/byteme-phase-2-benchmark` (Version 1, trạng thái `KernelWorkerStatus.COMPLETE`, chạy lúc `2026-11-21T16:52:33Z`).
- Nguồn dữ liệu máy đo: [kaggle_environment_manifest.json](kaggle_environment_manifest.json), [kaggle_benchmark_summary.json](kaggle_benchmark_summary.json), [kaggle_comparison.csv](kaggle_comparison.csv) và các báo cáo thô `phase{1,2}_B{0..7}_summary.json`, `phase{1,2}_B{0..7}_k6.txt`.
- Lưu ý dọn log: Các log thô cỡ lớn (`server_phase1.log`, `server_phase2.log`, `byteme-phase-2-benchmark.log`) được lưu cục bộ tại `.local/kaggle-final-logs/` và loại trừ khỏi commit Git để tránh làm phình kho lưu trữ; toàn bộ dữ liệu định lượng đối chứng đều nằm trong các tệp JSON/CSV tại thư mục này.

### Bảng thông số môi trường Kaggle (`kaggle_environment_manifest.json`)

| Thành phần | Giá trị ghi nhận thực tế |
| :--- | :--- |
| CPU | 4 vCPU `AMD EPYC 7B12` (2 core/socket, 2 thread/core) |
| Bộ nhớ RAM | 32,869,296 kB (xấp xỉ 31.35 GiB; 29.69 GiB khả dụng lúc khởi tạo) |
| Hệ điều hành và Kernel | Ubuntu 24.04.5 LTS (`Linux-6.18.55+-x86_64`) |
| Java và JVM Flags | OpenJDK 21.0.13.1, `-Xms2g -Xmx6g`, `open_in_view=false` |
| MySQL Server | `Ver 8.0.46-0ubuntu0.24.04.5` (chạy trực tiếp trên host cùng JVM và k6) |
| Công cụ tải k6 | `k6 v0.56.0` (xuất đủ phân vị `p(90)`, `p(95)`, `p(99)`, `max`) |
| Runtime Pool và Security | Biến môi trường benchmark đặt HikariCP max `50` (cấu hình ứng dụng mặc định là `10`), Tomcat max threads `200`, BCrypt cost `10` |
| Flyway trên Pha 2 | `1 (BASELINE)` sang `2 (SQL)` (`success = 1`) |

### Kiểm chứng SHA-256 và phân biệt mốc mã nguồn

- `application-phase1.jar` (từ tag `p1-frozen-for-phase2`, commit `510f6415b6af535ceec77213f0b0c7d5082123f7`): `14ee56eadd1b0dcfb799ae2468d97618fb5184800c61f60097096093ba7141d3`
- `application-phase2.jar` dùng trong lần chạy Kaggle này (đóng gói tại commit `155f97146565fff4924b51867ef90eae44804065`): `2ac410953e9cde7c0236d9a14b28edb6cdd29abed64929582e19c05ba40993c0`
- `benchmarks/b4_cart.js`: `bf1af7c96cfc7f01b01cdac865536d261477cf88b6e2234621300aa93621b86e` (chỉ chọn trong 17 món `ACTIVE`, loại trừ món `12` đang `INACTIVE` để đo thuần tranh chấp giỏ hàng cho cả hai pha)
- Lưu ý phạm vi phiên bản: Sau mốc `155f971`, mã nguồn tiếp tục có đợt hoàn thiện hợp đồng quản trị và bảo mật tại commit `c3f7ec2e57f54ca4a20cd257880e8c38845d635d` (bản đóng gói kiểm thử cục bộ có SHA-256 `64942E26230A88CA046AB72A88A23048D522C717B3FD9726F2EAEC948F5A4661`) và đợt làm sạch mã nguồn, biên tập tài liệu tiếp theo. Bộ số liệu Kaggle tại thư mục này thuộc artifact `155f971` và chưa chạy lại trên các bản JAR sau đó.

---

## 2. Bảng đối chiếu hiệu năng `B0` đến `B7` (Kaggle CPU)

| Kịch bản | P1 Reqs | P2 Reqs | P1 RPS | P2 RPS | P1 P50 (ms) | P2 P50 (ms) | P1 P95 (ms) | P2 P95 (ms) | P1 P99 (ms) | P2 P99 (ms) | P1 Max (ms) | P2 Max (ms) | P1 Fail % | P2 Fail % | Ghi chú ngưỡng và hành vi |
| :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :--- |
| **`B0` Historical Loop** | 24,961 | 24,921 | 138.52 | 138.30 | 578.31 | 653.85 | 6,235.48 | 6,186.77 | 7,672.54 | 7,592.77 | 10,370.99 | 9,018.58 | 0.00% | 0.00% | Bão hòa BCrypt (500 VUs, 4 vCPU); cả 2 vượt ngưỡng `p95<500ms` (k6 exit `99`) |
| **`B1` Menu Read** | 119,157 | 112,667 | 1,488.72 | 1,407.51 | 18.28 | 21.44 | 102.24 | 113.55 | 159.91 | 192.71 | 441.34 | 462.54 | 0.00% | 0.00% | 300 VUs trên 4 vCPU; cả 2 vượt nhẹ ngưỡng `p95<100ms` (exit `99`), 0 lỗi |
| **`B2` Search Read** | 86,952 | 85,254 | 1,448.72 | 1,420.40 | 6.84 | 7.01 | 45.71 | 49.91 | 70.51 | 73.33 | 112.22 | 136.09 | 0.00% | 0.00% | Đạt ngưỡng k6 (exit `0`), `p95 < 150ms` |
| **`B3` Auth Token** | 1,762 | 1,759 | 29.33 | 29.28 | 147.22 | 146.74 | 421.03 | 421.71 | 460.96 | 474.88 | 520.92 | 513.58 | 0.00% | 0.00% | Đạt ngưỡng k6 (exit `0`), trần CPU BCrypt cost=10 trên 4 vCPU |
| **`B4` Cart Ops** | 37,715 | 16,535 | 625.71 | 274.23 | 20.17 | 54.09 | 55.02 | 397.10 | 74.03 | 470.90 | 155.54 | 608.22 | 0.01% | 0.00% | P1 có 3 lỗi `Duplicate entry` trên `uq_cart_items_cart_food`; P2 `0` lỗi (`checks 100%`), P95 tăng vì khóa neo `users` tuần tự hóa 100 VUs trên 3 tài khoản (`>300ms`, exit `99`) |
| **`B5` Order List** | 37,714 | 39,543 | 626.73 | 657.11 | 11.19 | 9.92 | 67.65 | 54.58 | 94.66 | 83.23 | 164.58 | 158.01 | 0.00% | 0.00% | Two-Stage Fetch cải thiện +4.8% RPS, giảm P95 -19.3% và P99 -12.1% |
| **`B6` Checkout Race** | 6,231 | 4,771 | 154.69 | 118.24 | 10.75 | 25.48 | 28.14 | 70.94 | 34.95 | 89.97 | 81.13 | 119.86 | 47.89% | 47.18% | P1 phát sinh 7 phản hồi HTTP `5xx` (lỗi khóa lạc quan Hibernate trên `CartItem` chưa được ánh xạ) và bán lố `+8` suất; P2 `0` `5xx`, `0` `EMPTY_CART`, bảo toàn `275 / 275` đơn vị |
| **`B7` Mixed Workload** | 46,483 | 45,510 | 514.91 | 504.10 | 55.30 | 57.73 | 347.55 | 424.33 | 1,708.81 | 1,632.43 | 3,302.32 | 3,343.08 | 0.00% | 0.00% | Đạt ngưỡng k6 (exit `0`), `checks 100%` |

![So sánh Throughput RPS trên Kaggle CPU](rps_comparison.png)

![So sánh độ trễ P95 và P99 trên Kaggle CPU](p95_p99_latency_comparison.png)

---

## 3. Bằng chứng loại bỏ `N+1` (`B5`) và bảo toàn tồn kho (`B6`)

![B5 SQL Count và B6 Status Breakdown trên Kaggle CPU](b6_status_and_b5_sql.png)

### 3.1. Kiểm toán SQL `N+1` và phân trang trên `GET /api/orders` (`B5`)

Đo 20 yêu cầu sau khởi động ấm (mỗi phản hồi trả 5 đơn hàng) trên cùng tiến trình MySQL 8.0.46 của Kaggle:

| Chỉ số | Pha 1 (Lazy `Order.items`) | Pha 2 (Two-Stage Fetching) | Biến động |
| :--- | :---: | :---: | :--- |
| Net `Com_select` / request | `7.0` | **`3.0`** | **-57.1%** (cố định $O(1)$) |
| Net `Questions` / request | `12.0` | **`8.0`** | **-33.3%** |
| Kiểm tra phân trang (`b5_pagination_audit`) | 5/5 đạt | **5/5 đạt** | Trang 0 `[1008, 1001]`, Trang 1 `[1002, 1003]`, đúng sở hữu `userId=4` |

### 3.2. Kiểm toán cuộc đua Checkout (`B6`: 20 VUs, 40s, 3 tài khoản khách, 5 món `14..18` tổng tồn 275)

| Chỉ số chi tiết `B6` | Pha 1 Baseline | Pha 2 (mốc `155f971`) | Kết luận kỹ thuật |
| :--- | :---: | :---: | :--- |
| Đơn thành công (`201 Created`) | `133` (`3.283/s`) | `133` (`3.278/s`) | Tỷ lệ chốt đơn thành công thực chất giữ tương đương |
| Từ chối hết hàng (`409 Conflict`) | `2,972` | `2,251` | Phản hồi tranh chấp nghiệp vụ hợp lệ |
| Từ chối giỏ rỗng (`400 EMPTY_CART`) | `2` | **`0`** | Khóa neo `users` loại bỏ đan xen checkout trúng giỏ rỗng |
| Phản hồi lỗi máy chủ HTTP `5xx` (trường JSON `checkout_deadlocks_5xx`) | **`7`** | **`0`** | Ở P1 là `ObjectOptimisticLockingFailureException` (`StaleObjectStateException`) trên `CartItem` khi xóa giỏ đồng thời, không phải MySQL `1213` deadlock; P2 đạt `checks 100.00%` (`4,768/4,768`) |
| Độ trễ chờ khóa InnoDB (`row_lock_waits` / `time`) | `453` waits / `5,404 ms` | `3,290` waits / `83,442 ms` | Chi phí xếp hàng khóa dòng tuần tự để bảo toàn dữ liệu |
| Tổng đơn sau chạy (`total_orders`) | `141` (`8 + 133`) | `141` (`8 + 133`) | Khớp số đơn |
| Số dòng âm tồn kho (`neg_stock_count`) | `0` | `0` | Không phát sinh dòng âm trực tiếp |
| Kiểm toán bảo toàn 5 món `14..18` | **`FALSE` (`283` so với `275`, bán lố `+8`)** | **`TRUE` (`275 / 275`)** | Xem bảng đối soát từng món bên dưới |

#### Đối soát từng món trong `B6 Conservation`

| Food ID | Tồn khởi đầu | Pha 1 (tồn + đã bán = tổng) | Pha 1 Kết quả | Pha 2 (tồn + đã bán = tổng) | Pha 2 Kết quả |
| :---: | :---: | :---: | :---: | :---: | :---: |
| `14` | `80` | `46 + 34 = 80` | Khớp | `55 + 25 = 80` | **Khớp** |
| `15` | `30` | `0 + 32 = 32` (**bán lố +2**) | **SAI (`false`)** | `0 + 30 = 30` | **Khớp** |
| `16` | `45` | `22 + 24 = 46` (**lệch +1**) | **SAI (`false`)** | `13 + 32 = 45` | **Khớp** |
| `17` | `70` | `41 + 33 = 74` (**lệch +4**) | **SAI (`false`)** | `49 + 21 = 70` | **Khớp** |
| `18` | `50` | `30 + 21 = 51` (**lệch +1**) | **SAI (`false`)** | `23 + 27 = 50` | **Khớp** |

---

## 4. Nhận xét kỹ thuật và các đánh đổi được ghi nhận

1. **Phân loại chính xác lỗi của Pha 1 ở `B4` và `B6`:** Trong phiên đo trên Kaggle CPU, Pha 1 phát sinh `3` lỗi `Duplicate entry ... for key 'cart_items.uq_cart_items_cart_food'` ở `B4`, đồng thời trong `B6` bán lố `+8` suất tồn kho và trả `7` phản hồi HTTP `500`. Cần lưu ý rằng mặc dù kịch bản `b6_checkout.js` gom mọi phản hồi `status >= 500` vào bộ đếm mang tên `checkout_deadlocks`, đối chiếu `server_phase1.log` xác nhận cả `7` lỗi HTTP `500` trên Kaggle là `ObjectOptimisticLockingFailureException` (`StaleObjectStateException: Row was updated or deleted by another transaction` trên thực thể `CartItem` khi các luồng cùng tài khoản xóa giỏ đồng thời), khác với lỗi MySQL InnoDB Deadlock `1213`. Sang Pha 2, nhật ký `server_phase2.log` không ghi nhận bất kỳ lỗi nghiệp vụ, ngoại lệ khóa lạc quan chưa xử lý hay deadlock nào trong suốt chuỗi `B0` đến `B7`.
2. **Đánh đổi thông lượng và độ trễ trên điểm nóng `B4` và `B6`:** Khi `100` VUs cùng dồn vào `3` tài khoản thử nghiệm trong `B4`, khóa neo `UserRepository.lockIdForUpdate` buộc trung bình hơn 30 yêu cầu cùng lúc trên mỗi tài khoản phải xếp hàng tuần tự, làm RPS giảm từ `625.71` xuống `274.23` và `P95` tăng lên `397.10 ms` (vượt ngưỡng `300 ms` của `b4_cart.js`). Tương tự trong `B6`, `Innodb_row_lock_time` tăng từ `5,404 ms` lên `83,442 ms` và `P95` tăng từ `28.14 ms` lên `70.94 ms`, nhưng sản lượng đơn hợp lệ tạo thành công (`133` đơn, xấp xỉ `3.28` đơn/giây) giữ nguyên trong khi chấm dứt toàn bộ phản hồi `5xx` và hiện tượng bán vượt kho.
3. **Giới hạn đọc 300 VUs (`B1`) và hỗn hợp (`B0`) trên 4 vCPU:** Với cấu hình máy ảo dùng chung 4 vCPU (`AMD EPYC 7B12`), `B0` bão hòa tại phép băm `BCrypt cost = 10` (chiếm 25% lưu lượng của 500 VUs, đạt quanh mức `138` RPS ở cả hai pha) và `B1` vượt nhẹ ngưỡng `100 ms` (`102.24 ms` so với `113.55 ms`, `0%` lỗi). Trạng thái `COMPLETE` của notebook xác nhận quy trình đo hoàn tất, không đồng nghĩa mọi ngưỡng `thresholds` của k6 đều đạt. Hai kịch bản đọc tìm kiếm `B2` và tải hỗn hợp `B7` (`P99` giảm nhẹ từ `1,708.81 ms` xuống `1,632.43 ms`) đều vượt qua đầy đủ các ngưỡng kiểm tra của k6.
