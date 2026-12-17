# Đánh giá ByteMe pha 2

Kết quả chính thức lấy từ `phase2-official-20261216-111652-baseline-after.zip`. Đủ 24 lượt trên cùng phiên Kaggle. Đã đối chiếu các trung vị trong comparison.csv với các dòng operation=all của trials.csv.

Baseline `4767b0929cfa26627ebc97e84299bbf254781dbd` và bản tích hợp `4f63c549e81ef24b24635dea9dc009dcf45811f7` chạy trên Intel Xeon 2,20 GHz, hạn mức 4 CPU và 30 GiB RAM, Java 21.0.13.1, MySQL 8.4.9 và k6 1.2.3.

## So sánh trước và sau

Số liệu được lưu trong [bảng tổng hợp tích hợp](../kaggle/results/baseline-after/comparison.csv) và [kết quả từng lượt](../kaggle/results/baseline-after/trials.csv). Phiên đo riêng C có [bảng tổng hợp](../kaggle/results/baseline-after-c/comparison.csv) và [số liệu theo thao tác](../kaggle/results/baseline-after-c/trials.csv).

RPS, P95, P99 và tỉ lệ lỗi là trung vị của ba lượt mỗi bản. Số đơn vượt kho và số iteration bị bỏ là tổng ba lượt. Dấu — là trường thiếu hoặc không áp dụng.

| Kịch bản | Bản | RPS | P95 (ms) | P99 (ms) | Lỗi (%) | Đơn vượt kho | Iteration bỏ |
|---|---|---:|---:|---:|---:|---:|---:|
| Đọc | Baseline | 30,646 | 3227,337 | 4236,446 | 0 | — | 3317 |
| Đọc | Tích hợp | 49,988 | 63,857 | 91,327 | 0 | — | 0 |
| Login | Baseline | 28,998 | 2445,527 | 2607,757 | 0 | — | 3809 |
| Login | Tích hợp | 28,471 | 2472,306 | 2542,943 | 0 | — | 3710 |
| Checkout | Baseline | 35,955 | 862,035 | 879,338 | 71,875 | 2 | 0 |
| Checkout | Tích hợp | 36,994 | 859,673 | 861,824 | 0 | 0 | 0 |
| Hỗn hợp | Baseline | 32,900 | 440,976 | 995,566 | 0,101 | — | 7 |
| Hỗn hợp | Tích hợp | 32,992 | 112,158 | 134,571 | 0 | 0 | 0 |

RPS chia số request kết thúc cho thời gian quan sát của kịch bản, bao gồm thời gian chờ phản hồi sau mốc dừng phát tải nếu có. P95 và P99 tính trên các mẫu độ trễ HTTP của một lượt. Tỉ lệ lỗi chia số request có phản hồi ngoài dự kiến cho toàn bộ request đã thực hiện. Phản hồi checkout tranh chấp `409 INSUFFICIENT_STOCK` thuộc kết quả hết hàng dự kiến và có cột đếm riêng. Các iteration k6 không khởi chạy được có cột riêng, nằm ngoài mẫu số tỉ lệ lỗi.

Mỗi lượt ghi số đơn đã commit có món kiểm tra và số lượng mua trong các đơn đó. Khi mỗi đơn mua đúng một đơn vị, số đơn vượt kho bằng phần dương của số đơn đã commit trừ tồn đầu. Sai lệch tồn bằng tồn cuối cộng số đơn vị đã bán rồi trừ tồn đầu. Nếu một đơn mua số lượng khác một, runner vẫn báo số đơn vị vượt kho và để trống số đơn vượt kho. Đối chiếu số đơn đã commit theo SQL với số phản hồi 201 và giữ lại tồn đầu, tồn cuối cùng số phản hồi 409.

## Đối chiếu qua ba phiên notebook

| P95 của baseline (ms) | Phiên đầu | Phiên riêng C | Phiên tích hợp |
|---|---:|---:|---:|
| Đọc | 3209,708 | 2543,225 | 3227,337 |
| Login | 2348,714 | 1926,955 | 2445,527 |
| Checkout | 1003,223 | 755,651 | 862,035 |
| Hỗn hợp | 318,428 | 207,243 | 440,976 |

Phiên đầu còn bảng tổng hợp chép từ ảnh. Hai phiên sau có dữ liệu từng lượt. Dùng baseline cùng phiên để tính chênh lệch cải tiến.

Trong phiên tích hợp, P95 riêng của menu giảm từ 2189,858 xuống 5,300 ms, tìm kiếm từ 3360,405 xuống 4,704 ms và danh sách đơn từ 3850,588 xuống 83,375 ms trong kịch bản đọc. Với login riêng, P95 tăng nhẹ, P99 giảm và mỗi bản đều bỏ hơn 3700 iteration.

Trong ba lượt checkout, baseline ghi nhận 7, 9 và 9 đơn với tồn cuối 3, 2 và 2. Bản tích hợp ghi nhận 8 đơn, tồn cuối 0 và 24 phản hồi hết hàng dự kiến trong từng lượt. Mỗi lượt bắt đầu với 8 đơn vị và 32 yêu cầu.

### Kết quả đo riêng C trên Kaggle CPU

Nguồn là `phase2-official-20261216-082808-baseline-after-c.zip`, gồm 24 lượt của hai bản `4767b09` và `8a22249`. Bảng dưới lấy trung vị của ba giá trị P95 hoặc P99 theo lượt trong `trials.csv`. Chênh lệch P95 tính theo phần trăm so với baseline cùng phiên. Bảng tích hợp cuối cùng cần lấy cả hai bản từ phiên đo tích hợp.

| Kịch bản / thao tác | Baseline P95 (ms) | C P95 (ms) | Chênh lệch | Baseline P99 (ms) | C P99 (ms) |
|---|---:|---:|---:|---:|---:|
| read / menu | 2213,117 | 20,631 | −99,07% | 2816,554 | 2500,461 |
| login / login | 1926,955 | 1875,429 | −2,67% | 2112,684 | 1936,992 |
| read / all | 2543,225 | 4275,709 | +68,12% | 3278,960 | 4551,044 |

Menu có P95 giảm mạnh trong khi P99 vẫn ở mức 2,50 giây. Kịch bản đọc còn gồm tìm kiếm và danh sách đơn, với P95 gộp tăng trong lần đo này. Với đăng nhập, cả hai bản có 0% lỗi trên các request đã chạy và 0 phản hồi HTTP 429. RPS trung vị của đăng nhập giảm từ 37,291 xuống 36,721 request/giây, tổng số iteration bị bỏ tăng từ 2170 lên 2201. Vì vậy kết quả đăng nhập cho thấy P95 giảm nhẹ tại mức tải thực đạt được.

| Cải tiến | Bằng chứng để đối chiếu |
|---|---|
| A, cập nhật tồn kho khi checkout đồng thời | Xem từng lượt checkout với 32 yêu cầu và tồn đầu 8. Báo riêng số đơn commit, tồn cuối, số đơn vượt kho và sai lệch tồn. Bài đo này đánh giá checkout. Kiểm thử nhiều luồng của A cung cấp bằng chứng cho hành vi hủy đồng thời. |
| B, truy vấn và pool kết nối | Xem P95/P99 riêng cho tìm kiếm và danh sách đơn. Đối chiếu kế hoạch truy vấn hoặc số câu SQL do B đo với cùng bộ lọc và kích thước trang, cùng các mẫu Hikari trong lượt tải. |
| C, cache và giới hạn BCrypt | Xem độ trễ menu, tìm kiếm và đăng nhập theo endpoint. Đọc tỉ lệ lỗi và số 429 cùng bảng độ trễ. Các số đo tải đánh giá hiệu năng đã quan sát. Kiểm thử của C cung cấp bằng chứng về việc xóa cache và cấu hình CSP. |

Nếu chỉ đo bản trước và bản sau đầy đủ, chênh lệch quan sát được áp dụng cho tổ hợp cải tiến. Để ước lượng chênh lệch liên quan tới một nhiệm vụ riêng, đo thêm bản chỉ tích hợp nhiệm vụ đó trên cùng baseline, trong cùng phiên, và giữ nguyên dữ liệu cùng tải. Các phép đo ở một cấu hình Kaggle CPU mô tả hành vi tại cấu hình đó.
