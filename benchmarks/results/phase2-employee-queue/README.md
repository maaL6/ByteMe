# Tối ưu hàng đợi nhân viên trên Studio

Đo SQL thực tế được Hibernate gửi khi nhân viên gọi `GET /api/orders?page=2&size=20`.
Mỗi số SQL là trung vị năm phép đo toàn câu theo đồng hồ MySQL, bỏ hai lượt làm nóng.
Bản trước là `4f598bd`. Hai index mới được ẩn khi chạy SQL của bản trước trên cùng
50.000 đơn. Sau đó bật lại index và chạy SQL của bản sau.

| Bộ lọc | Lấy trang trước (ms) | Lấy trang sau (ms) | COUNT trước (ms) | COUNT sau (ms) |
|---|---:|---:|---:|---:|
| Hàng đợi mặc định | 59,952 | 1,239 | 52,008 | 20,837 |
| `PENDING` | 0,981 | 1,373 | 14,678 | 21,587 |
| Hàng đợi mặc định, `DELIVERY` | 71,7 | 1,41 | 28,589 | 15,736 |
| `COMPLETED` và `DINE_IN` | 1,006 | 1,067 | 23,738 | 22,825 |

Index `(created_at, id, status, order_type)` phục vụ trang đơn theo thứ tự
mới nhất. Câu đếm hàng đợi mặc định dùng `JSON_TABLE` và tra cứu bằng từng
trạng thái. Với bộ lọc loại đơn, MySQL có thể dùng index `(status, order_type)`.
Hai câu giữ nguyên bộ lọc, thứ tự, chi tiết trả về và tổng số đơn chính xác.
Migration V4 được kiểm tra trên dữ liệu đã có đủ 50.000 đơn.

## Kiểm tra cách đếm khi thay đổi phân bố

Đo cùng dữ liệu gốc và một bản sao có nhiều đơn đã hoàn thành. Bảng dưới
là trường hợp hàng đợi mặc định có lọc `DELIVERY`, đủ để thấy chi phí
của phép đếm phần bù khi số đơn đang chờ ít.

| Phân bố | Số đơn khớp | COUNT gốc (ms) | Đếm phần bù (ms) | Tra cứu từng trạng thái (ms) |
|---|---:|---:|---:|---:|
| Seed gốc | 16667 | 50,393 | 33,016 | 19,289 |
| Phần lớn đã hoàn thành | 334 | 2,11 | 51,059 | 1,128 |

## Kết quả HTTP tại 500 VU

MySQL 8.4.13 trong Docker, Java 21 và Node.js chạy trên Studio 4 CPU logic.
Mỗi biến thể chạy trên cùng schema, seed và kịch bản, với ba lượt độc lập,
làm nóng 5 giây, đo 15 giây và nghỉ 15 giây giữa các lượt. Backend được
khởi động lại khi chuyển biến thể. Giới hạn client là 10 giây.

Khoảng đo UTC từ `2026-11-28T10:27:02Z` đến `2026-11-28T10:31:36Z`.

| Biến thể | P95 mọi request (ms) | RPS thành công | Tỷ lệ lỗi |
|---|---:|---:|---:|
| Batch Fetching trước tối ưu (lượt Studio đã lưu) | 10.481,21 | 0 | 100% |
| Batch Fetching sau tối ưu | 10061,42 | 4,84 | 83,91% |
| CQRS sau tối ưu | 10041,3 | 4,94 | 83,311% |

P95 khi xảy ra nhiều timeout chịu ảnh hưởng của ngưỡng client.
Batch Fetching vẫn là mặc định. Phép đo trước/sau chính thức và quyết
định chọn CQRS dựa trên các lượt ghép cặp trên Kaggle. Lượt Studio trước
nằm trong [báo cáo đã lưu](../phase2-read-perf/README.md).

Maven verify qua 96 test trên MySQL, gồm kiểm tra quyền xem đơn và tổng
chính xác khi lọc theo loại đơn, khi trang rỗng và khi có trạng thái cũ.

- [SQL và kế hoạch thực thi trước](sql-before.json)
- [SQL và kế hoạch thực thi sau](sql-after.json)
- [Các phương án đếm đã thử](count-candidates.json)
- [Kiểm tra migration và số hàng](migration.tsv)
- [Ba lượt Batch Fetching](http-batch-500.jsonl) và [ba lượt CQRS](http-cqrs-500.jsonl)
