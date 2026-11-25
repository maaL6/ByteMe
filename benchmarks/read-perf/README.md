# Đo luồng đọc ByteMe trên máy cục bộ

Baseline chính thức vẫn ở [Kaggle](../../kaggle/results/phase1-baseline/README.md).
Kịch bản ở đây đo ứng dụng sau khi tích hợp Cache-Aside và phương án đọc đơn
được chọn. Kết quả cục bộ mô tả năng lực trên máy chạy, với ứng dụng, MySQL
và trình phát tải cùng chia sẻ tài nguyên.

Khởi tạo một database benchmark bằng schema và seed của cùng bản JAR, rồi
nạp thêm `python3 benchmarks/read-perf/seed.py` qua MySQL client. Seed bổ sung
dữ liệu để đạt 1.000 món, 5.000 người dùng và 50.000 đơn. Chạy ứng dụng và đo:

```sh
BYTEME_BASE_URL=http://127.0.0.1:18080 node benchmarks/read-perf/run.mjs > local-results.jsonl
```

Mỗi kịch bản chạy ở 50, 200 và 500 VU, ba lần mỗi mức. Mỗi lượt làm nóng
5 giây rồi gửi tải trong 15 giây. Biến `BYTEME_VUS`, `BYTEME_REPEATS`,
`BYTEME_WARM_SECONDS`, `BYTEME_DURATION_SECONDS` và `BYTEME_SCENARIOS` cho
phép điều chỉnh. Kịch bản Node.js chạy mô hình tải vòng kín với một request
đang xử lý cho mỗi VU, tái sử dụng kết nối HTTP và đăng nhập trước lúc đo.
Hai kịch bản báo P95, RPS thành công, tỷ lệ lỗi và phân bố status. Với kết
quả tổng hợp, lấy trung vị của chỉ số từ ba lượt đã lưu.

Thử nghiệm FULLTEXT tạo một bảng sao tách biệt trong DB benchmark, ghi số
kết quả và kế hoạch thực thi của từng truy vấn, rồi dọn bảng sao. Chạy
`MYSQL_PWD=<mật-khẩu-db-thử> python3 benchmarks/read-perf/search-comparison.py`.
Tùy chỉnh kết nối bằng `BYTEME_DB_HOST`, `BYTEME_DB_PORT`, `BYTEME_DB_USER`
và `BYTEME_DB_NAME`. API chính tiếp tục dùng LIKE.
