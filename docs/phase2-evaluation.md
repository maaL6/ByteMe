# Đánh giá ByteMe pha 2

**Trạng thái** Chờ chạy cặp bản trước và sau trên Kaggle CPU.

## Đối tượng đo

Bản trước dùng mã nghiệp vụ tại `510f641` cùng cấu hình quan sát của D. Bản sau gồm các cải tiến A, B và C đã tích hợp với D. Điền SHA đầy đủ của cả hai bản, phiên bản Kaggle Dataset, CPU, giới hạn CPU/RAM và phiên bản Java, MySQL, k6 từ `environment.json` của phiên đo chính thức.

Các kịch bản được lặp ba lần trên cùng phiên CPU. Mỗi lượt có một tiến trình Java và một database mới nạp từ cùng kịch bản sinh dữ liệu. Quy mô, phân phối tải và điều kiện đo được mô tả trong [hướng dẫn chạy](../kaggle/script/PHASE2.md).

## So sánh trước và sau

Các ô chờ lấy từ `comparison.csv`. RPS, P95, P99 và tỉ lệ lỗi là trung vị của ba giá trị theo lượt. Số đơn vượt kho là tổng của ba lượt độc lập với tồn đầu được cấp lại mỗi lượt.

| Kịch bản | Bản đo | RPS (request/s) | P95 (ms) | P99 (ms) | Tỉ lệ lỗi (%) | Đơn vượt kho |
|---|---|---:|---:|---:|---:|---:|
| Đọc | Trước | Chờ đo | Chờ đo | Chờ đo | Chờ đo | Không áp dụng |
| Đọc | Sau | Chờ đo | Chờ đo | Chờ đo | Chờ đo | Không áp dụng |
| Đăng nhập | Trước | Chờ đo | Chờ đo | Chờ đo | Chờ đo | Không áp dụng |
| Đăng nhập | Sau | Chờ đo | Chờ đo | Chờ đo | Chờ đo | Không áp dụng |
| Checkout tranh chấp | Trước | Chờ đo | Chờ đo | Chờ đo | Chờ đo | Chờ đo |
| Checkout tranh chấp | Sau | Chờ đo | Chờ đo | Chờ đo | Chờ đo | Chờ đo |
| Hỗn hợp | Trước | Chờ đo | Chờ đo | Chờ đo | Chờ đo | Chờ đo |
| Hỗn hợp | Sau | Chờ đo | Chờ đo | Chờ đo | Chờ đo | Chờ đo |

RPS chia số request kết thúc cho thời gian quan sát của kịch bản, bao gồm thời gian chờ phản hồi sau mốc dừng phát tải nếu có. P95 và P99 tính trên các mẫu độ trễ HTTP của một lượt. Tỉ lệ lỗi chia số request có phản hồi ngoài dự kiến cho toàn bộ request đã thực hiện. Phản hồi checkout tranh chấp `409 INSUFFICIENT_STOCK` thuộc kết quả hết hàng dự kiến và có cột đếm riêng. Các iteration k6 không khởi chạy được có cột riêng, nằm ngoài mẫu số tỉ lệ lỗi.

Mỗi lượt ghi số đơn đã commit có món kiểm tra và số lượng mua trong các đơn đó. Khi mỗi đơn mua đúng một đơn vị, số đơn vượt kho bằng phần dương của số đơn đã commit trừ tồn đầu. Sai lệch tồn bằng tồn cuối cộng số đơn vị đã bán rồi trừ tồn đầu. Nếu một đơn mua số lượng khác một, runner vẫn báo số đơn vị vượt kho và để trống số đơn vượt kho. Đối chiếu số đơn đã commit theo SQL với số phản hồi 201 và giữ lại tồn đầu, tồn cuối cùng số phản hồi 409.

## Diễn giải sau khi có dữ liệu

| Cải tiến | Bằng chứng để đối chiếu |
|---|---|
| A, cập nhật tồn kho khi checkout đồng thời | Xem từng lượt checkout với 32 yêu cầu và tồn đầu 8. Báo riêng số đơn commit, tồn cuối, số đơn vượt kho và sai lệch tồn. Bài đo này đánh giá checkout. Kiểm thử nhiều luồng của A cung cấp bằng chứng cho hành vi hủy đồng thời. |
| B, truy vấn và pool kết nối | Xem P95/P99 riêng cho tìm kiếm và danh sách đơn. Đối chiếu kế hoạch truy vấn hoặc số câu SQL do B đo với cùng bộ lọc và kích thước trang, cùng các mẫu Hikari trong lượt tải. |
| C, cache và giới hạn BCrypt | Xem độ trễ menu, tìm kiếm và đăng nhập theo endpoint. Đọc tỉ lệ lỗi và số 429 cùng bảng độ trễ. Các số đo tải đánh giá hiệu năng đã quan sát. Kiểm thử của C cung cấp bằng chứng về việc xóa cache và cấu hình CSP. |

Nếu chỉ đo bản trước và bản sau đầy đủ, chênh lệch quan sát được áp dụng cho tổ hợp cải tiến. Để ước lượng chênh lệch liên quan tới một nhiệm vụ riêng, đo thêm bản chỉ tích hợp nhiệm vụ đó trên cùng baseline, trong cùng phiên, và giữ nguyên dữ liệu cùng tải. Các phép đo ở một cấu hình Kaggle CPU mô tả hành vi tại cấu hình đó.
