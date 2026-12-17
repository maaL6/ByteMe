# ByteMe · Hệ thống đặt món cho nhà hàng

[Đặc tả nghiệp vụ](<docs/Project KTPM.md>) · [OpenAPI](src/main/resources/static/openapi.yaml) · [Quy trình đo trên Kaggle](kaggle/script/PHASE2.md) · [Bảng kết quả thực nghiệm](docs/phase2-evaluation.md)

## 1. Tổng quan bài toán

ByteMe phục vụ một nhà hàng nhận đơn ăn tại chỗ và giao tận nơi. Khách xem thực đơn, thêm món vào giỏ, đặt đơn và có thể hủy khi đơn còn chờ xác nhận. Nhân viên tiếp nhận và cập nhật tiến độ đơn. Quản trị viên quản lý món, giá và số lượng còn bán.

Giả sử bếp còn 8 suất và có 32 khách cùng đặt món, mỗi khách mua một suất. Nếu các giỏ đều hợp lệ, hệ thống phải tạo đúng 8 đơn, trả lời hết món cho 24 khách còn lại và ghi nhận tồn cuối bằng 0. Trong lúc đó, những khách đang xem thực đơn vẫn cần nhận được phản hồi nhanh. Hai nhu cầu này dẫn tới hai cách xử lý khác nhau trong ByteMe: thực đơn có thể dùng lại kết quả đọc gần đây, còn quyết định nhận đơn phải căn cứ vào tồn kho trong giao dịch hiện tại.

ByteMe dùng Java 21, Spring Boot, Spring Security với JWT RS256 và MySQL 8.4. Pha 2 giữ ứng dụng dạng monolith phân tầng. Controller nhận yêu cầu REST/JSON, Service thực thi quy tắc nghiệp vụ và Repository truy cập MySQL qua Spring Data JPA. Khi checkout, việc trừ kho, lưu đơn cùng tên và đơn giá tại thời điểm mua, rồi dọn giỏ diễn ra trong cùng một giao dịch. [Thiết kế kiến trúc](docs/architecture-single-restaurant.md) · [Thiết kế cơ sở dữ liệu](docs/database-design.md)

## 2. Các vấn đề và cải tiến ở pha 2

| Phần | Công việc | Hoàn thành khi|
| --- | --- | --- |
| A (Bảo) · Tính đúng khi xử lý đồng thời |Trừ và hoàn kho bằng một câu UPDATE … WHERE stock_quantity >= ?. Khóa đơn khi hủy, đổi trạng thái; khóa giỏ khi checkout. Viết test nhiều luồng. | N checkout vào món tồn K < N cho đúng K đơn, tồn về 0. Hai lệnh hủy cùng lúc chỉ hoàn kho một lần.|
| B (Long) · Hiệu năng cơ sở dữ liệu | Index cho cột lọc và sắp xếp, FULLTEXT cho tìm kiếm, bỏ N+1 ở danh sách đơn, chỉnh pool kết nối.| EXPLAIN không còn quét toàn bảng. Danh sách 20 đơn giảm từ 22 xuống khoảng 3 truy vấn. |
| C (Hưng) · Hiệu năng đọc và bảo vệ tài nguyên | Cache-aside cho menu và tìm kiếm, xóa cache khi Admin sửa món. Giới hạn số lần BCrypt chạy song song. Thêm CSP. | Có test cache (đọc lần hai không chạm DB, sửa món thì cache bị xóa, checkout không đọc cache). P95 của menu và đăng nhập giảm theo số đo của D. |
| D (Minh) · Quan sát và đánh giá | Bật metric Actuator và Micrometer. Viết 4 kịch bản k6 (đọc, đăng nhập, checkout tranh chấp, hỗn hợp) và dữ liệu lớn. Đo trước khi merge, đo lại sau, viết báo cáo.
 | Có bảng trước/sau cho từng kịch bản (RPS, P95, P99, tỉ lệ lỗi, số đơn bán vượt kho) trên cùng cấu hình Kaggle CPU. |

### 2.1. A · Giữ đúng tồn kho khi đặt và hủy đơn

Ở pha 1, hai giao dịch có thể cùng đọc một giá trị tồn rồi ghi đè kết quả của nhau. Hai yêu cầu hủy cũng có thể cùng thấy đơn còn được phép hủy. Pha 2 chuyển phép trừ kho thành một lệnh UPDATE có điều kiện đủ tồn. Checkout khóa giỏ, xử lý món theo thứ tự mã món để giảm nguy cơ khóa chéo và chỉ tạo đơn khi giữ được đủ số lượng cho mọi món. Khi hủy hoặc chuyển trạng thái, hệ thống khóa dòng đơn trước khi quyết định có hoàn kho hay không.

Các tình huống hai yêu cầu checkout cùng giỏ hoặc cùng hủy một đơn được kiểm tra riêng bằng [kiểm thử đồng thời](https://github.com/ryuuch1/ByteMe/blob/4f63c54/src/test/java/org/example/ConcurrencyBaselineTest.java).

Bảng dưới đối chiếu kết quả checkout trên Kaggle giữa baseline và bản tích hợp A+B+C. Mỗi lượt bắt đầu với 8 suất và 32 yêu cầu đồng thời, mỗi yêu cầu mua một suất.

| Bản | Lượt | Đơn đã lưu | Tồn cuối (suất) | Đơn vượt kho | Sai lệch tồn (suất) | Phản hồi hết hàng đúng dự kiến | Lỗi ngoài dự kiến |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Baseline | 1 | 7 | 3 | 0 | 2 | 0 | 25 |
| Baseline | 2 | 9 | 2 | 1 | 3 | 0 | 23 |
| Baseline | 3 | 9 | 2 | 1 | 3 | 0 | 23 |
| Tích hợp | 1 | 8 | 0 | 0 | 0 | 24 | 0 |
| Tích hợp | 2 | 8 | 0 | 0 | 0 | 24 | 0 |
| Tích hợp | 3 | 8 | 0 | 0 | 0 | 24 | 0 |

Sai lệch tồn bằng tồn cuối cộng số suất đã bán rồi trừ tồn đầu. Ở lượt baseline đầu tiên, 7 đơn đã lưu tương ứng với 7 suất đã bán. Lẽ ra còn 1 suất, nhưng hệ thống ghi còn 3, tức lệch 2 suất dù chưa bán vượt kho. Bản tích hợp bán đủ 8 suất trong cả ba lượt. Mỗi lượt, 24 yêu cầu còn lại nhận phản hồi `409 INSUFFICIENT_STOCK` đúng dự kiến. [Báo cáo đối soát](docs/phase2-evaluation.md)

### 2.2. B · Giảm chi phí tìm món và đọc danh sách đơn

Trước cải tiến, tìm từ khóa giữa tên hoặc mô tả món bằng LIKE có thể buộc MySQL duyệt nhiều dòng. Khi nhân viên mở trang 20 đơn, ứng dụng còn có thể gửi thêm một truy vấn cho mỗi đơn để lấy các món đi kèm.

Nhóm bổ sung chỉ mục cho các đường truy vấn thường dùng. Với từ khóa phù hợp, MySQL dùng FULLTEXT ngram để chọn món có khả năng khớp rồi kiểm tra lại điều kiện LIKE. Với danh sách đơn, Hibernate lấy các dòng món theo lô. Kiểm thử trang 20 đơn ghi nhận 3 câu SQL gồm đếm đơn, lấy trang và lấy các món của cả trang. Trong phép đo riêng bằng EXPLAIN ANALYZE, truy vấn tìm “phở” giảm từ 4,41 xuống 0,25 ms. Đây là thời gian thực thi truy vấn trên bộ dữ liệu của bài đo SQL. [Báo cáo đo truy vấn của B](https://github.com/ryuuch1/ByteMe/blob/4f63c54/docs/benchmarks/task-b.md)

### 2.3. C · Phục vụ các lượt đọc lặp lại và kiểm soát đăng nhập

Ở pha 1, mỗi lần xem thực đơn đều cần đọc MySQL. Pha 2 dùng Caffeine để lưu danh sách, chi tiết và kết quả tìm món trong bộ nhớ, mặc định 30 giây. Khi quản trị viên sửa thực đơn, ứng dụng xóa dữ liệu cache liên quan. Sau một giao dịch đặt hoặc hủy, số tồn hiển thị có thể chậm cập nhật trong thời gian cache còn hiệu lực. Checkout luôn kiểm tra tồn trong MySQL.

Với đăng nhập, một semaphore giới hạn số phép BCrypt chạy đồng thời. Khi hết thời gian chờ, ứng dụng có thể trả 503 AUTH_BUSY. Nhóm cũng bổ sung chính sách Content Security Policy (CSP) và cấu hình hạn chế truy cập Swagger/OpenAPI.

| Thao tác trong phiên đo riêng C | P95 baseline (ms) | P95 bản C (ms) |
| --- | ---: | ---: |
| Xem menu | 2.213,117 | 20,631 |
| Tìm món | 2.551,646 | 39,478 |
| Đọc danh sách đơn | 2.920,163 | 4.436,745 |
| Toàn bộ kịch bản đọc | 2.543,225 | 4.275,709 |
| Đăng nhập | 1.926,955 | 1.875,429 |

Trong tải có nhiều lượt đọc lặp lại, P95 xem menu giảm 99,07% và tìm món giảm 98,45%. Danh sách đơn nằm ngoài cache thực đơn. P95 của thao tác này tăng 51,93% trong phiên đo riêng C, nhưng phép đo chưa xác định nguyên nhân của mức tăng. P95 toàn kịch bản được tính trên các yêu cầu đọc của từng lượt. Với đăng nhập, P95 giảm nhẹ trong khi thông lượng cũng giảm từ 37,291 xuống 36,721 yêu cầu/giây. [Phân tích phiên đo riêng C](docs/phase2-evaluation.md)

### 2.4. D · Tổ chức thực nghiệm và đối chiếu kết quả

Nhóm bổ sung profile benchmark với Spring Boot Actuator và Micrometer để thu số liệu HTTP, JVM và pool kết nối. Script SQL chuẩn bị dữ liệu chung. k6 phát bốn loại tải gồm đọc, đăng nhập, checkout tranh chấp và hỗn hợp. Trình chạy Python điều phối các lượt đo, thu mẫu Prometheus và đối soát đơn với tồn kho sau checkout. Nhờ vậy, một phản hồi 409 do hết món được ghi nhận là kết quả nghiệp vụ dự kiến, còn sai lệch giữa số đơn và tồn cuối vẫn được phát hiện qua SQL. [Dữ liệu thực nghiệm](scripts/phase2-seed.sql) · [Kịch bản k6](kaggle/script/phase2.js) · [Trình chạy và tổng hợp](kaggle/script/run_phase2.py)

Nhóm chạy baseline tại `4767b09`, sau đó thực hiện hai phiên so sánh: baseline với bản riêng C `8a22249`, và baseline với bản tích hợp `4f63c54`. Mỗi phiên so sánh gồm 2 bản × 4 kịch bản × 3 lượt = 24 lượt. Mọi chênh lệch được tính với baseline chạy lại trong cùng phiên. Phiên baseline đầu tiên còn bảng tổng hợp từ ảnh. Hai phiên so sánh có dữ liệu theo lượt để kiểm tra lại kết quả.

## 3. Kết quả bản tích hợp và phạm vi kết luận

Bảng dưới lấy từ phiên Kaggle CPU có hạn mức 4 CPU và 30 GiB RAM. P95 là ngưỡng thời gian mà khoảng 95% yêu cầu trong một lượt đã hoàn tất. Mỗi ô P95 là trung vị của ba giá trị P95 theo lượt. RPS là số yêu cầu hoàn thành mỗi giây, cũng lấy trung vị của ba lượt.

| Kịch bản | P95 baseline (ms) | P95 tích hợp (ms) | RPS baseline → tích hợp |
| --- | ---: | ---: | ---: |
| Đọc | 3.227,337 | 63,857 | 30,646 → 49,988 |
| Đăng nhập | 2.445,527 | 2.472,306 | 28,998 → 28,471 |
| Checkout tranh chấp | 862,035 | 859,673 | 35,955 → 36,994 |
| Hỗn hợp | 440,976 | 112,158 | 32,900 → 32,992 |

Bản tích hợp cải thiện rõ nhất ở kịch bản đọc: P95 giảm 98,02% và số lượt k6 không kịp khởi chạy giảm từ 3.317 xuống 0 trong ba lượt. Riêng thao tác xem danh sách đơn, P95 giảm từ 3.850,588 xuống 83,375 ms. Kết quả HTTP này phản ánh toàn bộ bản tích hợp. Số truy vấn ở mục 2.2 là bằng chứng trực tiếp cho thay đổi ở tầng dữ liệu.

Với checkout, thời gian phản hồi thay đổi ít nhưng cả ba lượt đều bán đúng số suất còn lại. Với đăng nhập, P95 tăng nhẹ và thông lượng giảm nhẹ. Thực nghiệm tại cấu hình này chưa cho thấy đăng nhập nhanh hơn sau tích hợp. [Bảng đầy đủ gồm P99, tỷ lệ lỗi, số đơn vượt kho và lượt bị bỏ](docs/phase2-evaluation.md)

## 4. Chạy ứng dụng và tái lập thực nghiệm

### 4.1. Khởi động bằng Docker Compose

Để demo đúng bản tích hợp đã đo, dùng mã nguồn tại commit `4f63c54`. Với một thư mục mới, có thể lấy đúng phiên bản bằng các lệnh sau.

```powershell
git clone https://github.com/ryuuch1/ByteMe.git ByteMe-demo
cd ByteMe-demo
git switch --detach 4f63c54
```

Từ thư mục chứa compose.yaml, dùng Docker Compose và Python 3 để chuẩn bị khóa JWT rồi khởi động MySQL và backend. Ví dụ dưới đây bật Swagger công khai cho buổi demo trên máy cá nhân.

```powershell
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install cryptography==50.0.2
.\.venv\Scripts\python.exe scripts/generate-keys.py
.\.venv\Scripts\python.exe scripts/prepare-docker-keys.py
$env:APP_SWAGGER_PUBLIC = "true"
docker compose up --build -d
docker compose ps
```

Nạp dữ liệu mẫu một lần vào cơ sở dữ liệu demo mới.

```powershell
docker compose exec mysql sh -c 'mysql -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DATABASE" < /opt/byteme/seed.sql'
```

### 4.2. Thử luồng đặt món và chạy kiểm thử

Mở [Swagger UI trên máy đang chạy ByteMe](http://localhost:8080/swagger-ui/index.html). Dữ liệu mẫu có khách `an.customer@byteme.example`, nhân viên `huong.employee@byteme.example` và quản trị viên `admin@byteme.example`. Mật khẩu demo chung là `ByteMeDemo!2026`.

1. Đăng nhập bằng tài khoản khách qua `POST /api/auth/token`, lấy access token và nhập vào Authorize.
2. Gọi `GET /api/foods`, chọn một món còn hàng và dùng `POST /api/cart/items` để thêm vào giỏ.
3. Gọi `POST /api/orders` với JSON `{"orderType":"DINE_IN","tableNumber":"B05","paymentMethod":"CASH"}`. Lưu mã đơn, kiểm tra lại bằng `GET /api/orders/{orderId}` rồi gọi `GET /api/cart` để xem giỏ sau checkout.

Để chạy toàn bộ kiểm thử tự động, dùng JDK 21, bật Docker cho Testcontainers và chạy `.\mvnw.cmd test` trên Windows hoặc `./mvnw test` trên Linux/macOS. Bộ kiểm thử ở bản tích hợp bao gồm quy tắc phân tầng, nghiệp vụ, truy cập dữ liệu, cache và các thao tác đồng thời. [Đặc tả 18 ca sử dụng](<docs/Project KTPM.md>) · [Báo cáo kiểm thử bảo mật](docs/security-report.md)

### 4.3. Chạy lại phép so sánh trên Kaggle

Đóng gói đúng hai commit cần so sánh vào cùng dataset với công cụ đo. Gắn dataset vào notebook, chọn CPU và chạy thử với `SMOKE = True`. Khi chạy chính thức bản baseline và bản tích hợp, đặt `SMOKE = False` và `INCLUDE_AFTER = True`. Tải toàn bộ thư mục kết quả ngay sau khi phiên hoàn tất. File `comparison.csv` cho biết kết quả tổng hợp, `trials.csv` lưu từng lượt và từng thao tác, còn `environment.json` ghi cấu hình máy để đối chiếu. [Hướng dẫn đóng gói và chạy từng bước](kaggle/script/PHASE2.md) · [Notebook pha 2](kaggle/script/byteme_phase2.ipynb) · [Kết quả pha 1](kaggle/results/phase1-baseline/README.md)
