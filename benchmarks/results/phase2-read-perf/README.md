# Kết quả luồng đọc ByteMe trên Studio

Phạm vi là bản chỉ có Người 2, mặc định Cache-Aside với Batch Fetching.
Đây là kết quả cục bộ sau cải tiến. Baseline trước cải tiến và phép đo
ghép cặp chính thức thuộc bộ benchmark Kaggle.

- Lượt đo xen kẽ từ `2026-11-28T09:40:56Z` đến `2026-11-28T09:47:47Z`.
- Đo xác nhận 500 VU từ `2026-11-28T09:49:56Z` đến `2026-11-28T09:53:30Z`.
- Studio AMD EPYC 7B13 với 4 CPU logic và giới hạn RAM khoảng 13,6 GiB.
- Java 21.0.13.1, Spring Boot 3.5.16, MySQL 8.4.13 trong Docker và Node.js 20.20.2.
- JVM 512 MiB–2 GiB, platform threads, Hikari tối đa 50 kết nối và tối thiểu 10 kết nối rảnh. DEBUG tắt.
- 1.000 món, 5.000 người dùng, 50.000 đơn và 149.992 dòng chi tiết.
- Mỗi lượt làm nóng 5 giây rồi phát tải 15 giây, một request đang xử lý cho mỗi VU.

## P95, throughput và lỗi

Mỗi ô là trung vị của ba lượt đo. RPS chỉ tính phản hồi HTTP 200.
Ở mức 500 VU, dùng lượt đo độc lập cho mỗi kịch bản, với backend khởi
động mới khi chuyển kịch bản và nghỉ 15 giây giữa các lượt. Điều này
giảm ảnh hưởng của hàng đợi còn sót lại sau khi MySQL quá tải trong
lượt đo xen kẽ.

| Kịch bản | VU | P95 (ms) | RPS thành công | Lỗi |
|---|---:|---:|---:|---:|
| browse | 50 | 206,51 | 571,87 | 0% |
| browse | 200 | 620,48 | 767,27 | 0% |
| browse | 500 | 1542,27 | 506,01 | 0% |
| employee-queue | 50 | 5281,22 | 17,1 | 0% |
| employee-queue | 200 | 10004 | 7,42 | 45,54% |
| employee-queue | 500 | 10481,21 | 0 | 100% |

## P95 theo endpoint (ms)

| Endpoint | 50 VU | 200 VU | 500 VU |
|---|---:|---:|---:|
| `GET /api/foods` | 122,26 | 373,6 | 1442,12 |
| `GET /api/foods/search` | 252,8 | 756,94 | 1606,98 |
| `GET /api/foods/{id}` | 137,93 | 418,71 | 1439,78 |
| `GET /api/orders` | 5281,22 | 10004 | 10481,21 |

## Kết luận

- `browse` **chưa đạt** mục tiêu tại 500 VU. P95 là 1542,27 ms và tỷ lệ lỗi là 0%.
- `employee-queue` **chưa đạt** mục tiêu tại 500 VU. P95 là 10481,21 ms và tỷ lệ lỗi là 100%.
- Có 2.053 request không nhận được mã HTTP. Trình phát tải ghi mã 0 khi gặp lỗi kết nối hoặc hết thời gian chờ 10 giây. P95 sát 10 giây ở lượt quá tải chịu ảnh hưởng của giới hạn này.
- Bộ Maven verify qua 95 test trên MySQL 8.4, gồm ArchUnit và Testcontainers.
- Với bộ lọc `PENDING` và giới hạn 20 đơn, `EXPLAIN ANALYZE` cho thấy MySQL đọc 20 hàng từ index ghép thay vì quét 50.000 hàng. Truy vấn hàng đợi mặc định vẫn quét bảng khi lọc nhiều trạng thái.
- FULLTEXT ngram bỏ sót từ khóa một ký tự và ký tự literal trong bộ thử nên API giữ LIKE.

## Dữ liệu thô

- [18 lượt đo HTTP xen kẽ](http-interleaved.jsonl).
- [6 lượt đo riêng tại 500 VU](http-isolated-500.jsonl). Cả hai tệp đều ghi mã phản hồi và độ trễ event loop.
- [Kế hoạch thực thi truy vấn đơn](order-plans.txt)
- [Đối chiếu LIKE và FULLTEXT](search-comparison.jsonl)
- [Số lượng dữ liệu và phiên bản MySQL](dataset.tsv)
- [Kiểm tra migration trên schema pha 1](migration.tsv)
- [Kịch bản đo](../../read-perf/README.md)
