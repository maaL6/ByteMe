# Chạy phép đo ByteMe trên Kaggle CPU

## Chọn bản đo

- **baseline** là commit từ `510f641` đã tích hợp phần quan sát của D, trước khi tích hợp A, B và C. Cả hai bản đều cung cấp metrics với profile `benchmark`.
- **after** là commit đã tích hợp A, B, C và D. Nếu đo riêng A, B hoặc C, dùng cùng baseline và tạo thêm bundle cho từng commit cần đo. Các bản chỉ khác nhau ở mã và cấu hình cần đánh giá. Một bản sau chuỗi merge A → B → C cho biết chênh lệch tích lũy đến mốc đó.

## Đóng gói

Tại thư mục gốc của từng checkout sạch đã commit, chạy bằng Bash với JDK 21. Tạo các bundle dưới cùng một thư mục dataset. Nếu SQL nằm trong các tệp migration riêng, truyền chúng theo thứ tự áp dụng. Nếu `schema.sql` đã chứa thay đổi của migration thì bỏ migration tương ứng khỏi lệnh.

```bash
# Checkout ở commit baseline có metrics của D
bash scripts/package-phase2.sh /tmp/byteme-phase2/baseline

# Checkout ở commit after, ví dụ khi schema.sql đã chứa đầy đủ schema
bash scripts/package-phase2.sh /tmp/byteme-phase2/after

# Từ checkout chứa công cụ D
mkdir -p /tmp/byteme-phase2/harness
cp --parents kaggle/script/run_phase2.py kaggle/script/phase2.js scripts/phase2-seed.sql \
  /tmp/byteme-phase2/harness/
```

Bundle có `application.jar`, `schema.sql`, `commit.txt` và các tệp `migration-*.sql` nếu có. Runner nạp schema, dữ liệu tổng hợp chung rồi tới migration trước khi khởi động app. Dùng SQL tương thích với dữ liệu mẫu tại thời điểm áp dụng migration.

## Chạy một phiên Kaggle

1. Đưa các thư mục `baseline/`, `after/` và `harness/` vào cùng một Kaggle Dataset. Ghi lại phiên bản dataset. Khi A, B và C đang phát triển, có thể đưa `baseline/` cùng `harness/` lên trước và đặt `INCLUDE_AFTER = False` để lấy số đo ban đầu.
2. Nhập notebook `byteme_phase2.ipynb`, gắn dataset, chọn **Accelerator → None** và bật Internet để cài công cụ.
3. Đặt `SMOKE = True` để kiểm tra cài đặt, schema, xác thực và bốn kịch bản. Sau đó đổi thành `False` để chạy chính thức. Notebook dùng thư mục đầu ra riêng cho từng lần chạy.
4. Đặt `INCLUDE_AFTER = True` khi đã có bundle sau cải tiến và chạy lại cả hai bản trong cùng phiên CPU. Runner chạy tuần tự, đổi thứ tự hai bản ở lượt lặp chẵn và ghi thông tin máy cùng checksum vào `environment.json`. Khi thêm biến thể riêng, đưa chúng vào `EXTRA_VARIANTS` trước khi chạy.
5. Tải thư mục `/kaggle/working/phase2-official-*` từ kết quả notebook. Dùng `comparison.csv` để điền bảng và `trials.csv` để đối chiếu từng lượt hoặc từng nhóm request. Mỗi lượt có `summary.json`, dữ liệu k6 nén, mẫu Prometheus và log.

## Tải và dữ liệu

Mỗi lượt tạo database mới với 257 tài khoản tổng hợp, 20 nhóm món, 5.000 món, 80.000 đơn lịch sử và hai dòng món mỗi đơn. Runner khởi động app với heap 512 MB đến 2 GB. Trước mỗi phép đo, runner kiểm tra menu có 236 món, tìm kiếm có 89 kết quả và danh sách đơn trả 20 dòng trong tổng số 16.000 đơn khớp bộ lọc. Sau đó k6 làm nóng luồng đọc 10 giây. Cấu hình benchmark nâng giới hạn đăng nhập sẵn có lên 1.000.000 request mỗi cửa sổ 900 giây cho cả hai bản để bài đo đi qua BCrypt. Pool Hikari lấy cấu hình từ từng bản.

| Kịch bản | Tải mỗi lượt chính thức | Request được đo |
|---|---|---|
| Đọc | 50 iteration/giây trong 60 giây | Chia đều menu theo nhóm 1, tìm `Noodle`, danh sách 20 đơn `PENDING` tại bàn dưới quyền nhân viên |
| Đăng nhập | 50 iteration/giây trong 60 giây | Đăng nhập đúng mật khẩu, xoay vòng 192 tài khoản khách |
| Checkout tranh chấp | Một đợt 32 VU, mỗi VU gửi một lần | 32 giỏ có sẵn một đơn vị của món tồn 8. Các VU chờ cùng một mốc 1 giây kể từ khi kịch bản khởi động |
| Hỗn hợp | 30 iteration/giây trong 60 giây | 40% menu, 20% tìm kiếm, 20% danh sách đơn, 10% đăng nhập, 10% thêm một món rồi checkout nếu thêm thành công |

Với checkout tranh chấp, kiểm tra đồng thời `committed_orders = 8`, `final_stock = 0`, `oversold_orders = 0`, `stock_discrepancy = 0` và số phản hồi từ từng loại. RPS của đợt checkout tính từ mốc phát tải đến phản hồi cuối và chỉ so sánh giữa các đợt checkout cùng cấu hình.

## Đọc metrics

- k6 tính thời gian gửi, đợi và nhận HTTP cho từng request. P95 và P99 trong CSV lấy từ các mẫu đó, gồm cả phản hồi lỗi và phản hồi hết hàng. Đối chiếu từng endpoint trong `trials.csv` trước khi diễn giải số gộp. [Grafana k6 Built-in metrics](https://grafana.com/docs/k6/latest/using-k6/metrics/reference/)
- `http_429`, `stock_conflicts`, `dropped_iterations` và `scrape-errors.json` giúp kiểm tra điều kiện đo. Đối với phép đo đăng nhập, nếu có 429, trình bày số này cạnh độ trễ vì phản hồi giới hạn hoặc từ chối có thể làm giảm P95. Nếu k6 bỏ iteration, ghi nhận mức tải thực đạt được và số iteration bị bỏ.
- `/actuator/prometheus` dùng trên loopback với JWT. Snapshot lấy trước, trong và sau phép đo. Theo dõi `http_server_requests_seconds_count` theo URI và mã trạng thái, `process_cpu_usage`, `jvm_gc_pause_seconds_count`, `hikaricp_connections_active` và `hikaricp_connections_pending`. Đồng hồ tích lũy lấy chênh lệch giữa các snapshot, còn gauge đọc theo thời điểm lấy mẫu. [Spring Boot 3.5 Actuator Metrics](https://docs.spring.io/spring-boot/3.5/reference/actuator/metrics.html)
