# ADR-02 — Hiệu năng luồng đọc ByteMe

## Phạm vi và mục tiêu

Người 2 tối ưu thực đơn, đọc giỏ hàng và danh sách đơn trên một backend
Spring Boot dùng MySQL. Mục tiêu là P95 dưới 500 ms cho `browse` và
`employee-queue` ở 500 VU với tỷ lệ lỗi dưới 1%. Việc xác nhận cải thiện
trước/sau dùng cùng seed, kịch bản và cấu hình Kaggle CPU. Baseline lịch sử
có P95 khoảng 8,56 giây từ kịch bản trộn đọc và đăng nhập. Số đo đó chỉ
dùng để mô tả hiện trạng của lần chạy cũ.

- [Baseline pha 1 trên Kaggle](../../kaggle/results/phase1-baseline/README.md)
- [Kịch bản benchmark và tham số chạy](../../benchmarks/read-perf/README.md)
- [Kết quả thực tế trên Studio](../../benchmarks/results/phase2-read-perf/README.md)

## Cache-Aside cho thực đơn

Dùng Caffeine cục bộ cho danh sách theo danh mục và chi tiết theo mã món.
Cache miss tải từ MySQL, giữ kết quả trong 3 giây. Spring gom các lần tải
đồng thời cùng khóa trong một instance. Một thay đổi của Admin có thể đổi
cả danh mục và trạng thái bán, nên sau commit ứng dụng xóa cache chi tiết
liên quan và tất cả cache danh sách. Rollback giữ cache đã có. Tồn kho hiển
thị được phép trễ trong thời gian TTL. Checkout vẫn xác thực tồn kho từ
MySQL trước khi ghi đơn.

Cache cục bộ phù hợp với cấu hình benchmark một instance. Nếu mở rộng nhiều
instance, việc đồng bộ xóa cache giữa các instance cần được đánh giá lại.

## Batch Fetching và CQRS dùng chung MySQL

Luồng đọc cũ phát sinh Chatty I/O khi Hibernate tải chi tiết riêng cho từng đơn.
Batch Fetching dùng kích thước 32 cho collection chi tiết. Giỏ hàng đọc
bằng fetch join riêng để lấy giỏ và dòng giỏ trong một truy vấn, sau đó
nạp thông tin món theo nhóm. Các thao tác ghi dùng các đường truy vấn hiện có.

Biến thể CQRS đọc một trang header theo quyền và bộ lọc, lấy snapshot
chi tiết theo nhóm ID rồi đếm tổng. Hai cách dùng cùng công thức tính tiền
từ snapshot và cùng thứ tự trả kết quả. Test MySQL kiểm tra quyền, thứ tự
khi trùng thời điểm tạo, bộ lọc, trang rỗng và giới hạn số câu SQL. Bật biến
thể bằng `BYTEME_ORDERS_CQRS_ENABLED=true`.

Batch Fetching là mặc định trong lúc chờ phép đo ghép cặp trên Kaggle.
Chỉ chọn CQRS nếu P95 thấp hơn Batch Fetching trong cả ba cặp lượt đo và
giữ RPS thành công cùng tỷ lệ lỗi ít nhất ngang bản đối chứng.

Hai index ghép hỗ trợ truy vấn lọc một trạng thái và lịch sử theo người dùng.
Kế hoạch thực thi trên dữ liệu thử vẫn quét bảng với hàng đợi mặc định lọc
nhiều trạng thái. Vì vậy lợi ích của index cần được đánh giá theo từng bộ lọc.

## Tìm kiếm và cấu hình runtime

Thử nghiệm FULLTEXT ngram bỏ sót từ khóa một ký tự và các ký tự literal
`%`, `_` và `!` so với hợp đồng tìm chuỗi con. API tiếp tục dùng LIKE.
Giữ các tham số virtual threads và Hikari trong bộ chạy benchmark để đo
riêng trên Kaggle. Bản Studio dùng Batch Fetching, platform threads và
Hikari tối đa 50 kết nối. Cấu hình ứng dụng thông thường giữ các giá trị
runtime hiện có.

## Tài liệu thiết kế

- [Cache-Aside](https://learn.microsoft.com/en-us/azure/architecture/patterns/cache-aside)
- [CQRS dùng chung kho dữ liệu](https://learn.microsoft.com/en-us/azure/architecture/patterns/cqrs)
- [Chatty I/O và N+1](https://learn.microsoft.com/en-us/azure/architecture/antipatterns/chatty-io/)
