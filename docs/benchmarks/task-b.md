# Kiểm chứng hiệu năng MySQL của nhiệm vụ B

Bản trước dùng schema tại `36cba62` và truy vấn tìm kiếm LIKE. Bản sau dùng schema tại `9f65a8f` và truy vấn tìm kiếm FULLTEXT kết hợp điều kiện LIKE để giữ phép lọc chuỗi con. Các truy vấn còn lại giữ cùng bộ lọc và thứ tự. Trong lần đo gốc ở bảng dưới, script đối chiếu dãy ID trả về hoặc giá trị đếm trước khi đo từng cặp.

Hai database chạy tuần tự trên cùng một MySQL Community Server 8.4.2, Windows, với InnoDB buffer pool 512 MiB. Mỗi database nạp cùng `seed.sql` và cùng file sinh bởi `generate-bulk-data.py --seed 2026` với kích thước mặc định. Số dòng đo được trong mỗi database là 2.018 món, 20.008 người dùng, 200.008 đơn hàng và 600.016 dòng món trong đơn.

Script cập nhật thống kê bảng và thực thi mỗi truy vấn một lần trước khi thu kế hoạch. Thời gian trong bảng là trung vị thời gian kết thúc của iterator gốc qua 9 lần `EXPLAIN ANALYZE` mỗi bản, tính bằng ms. Cột `rows` của `EXPLAIN` là ước tính của optimizer. Các phép đo chạy trực tiếp trên MySQL local. Độ trễ HTTP và kết quả Kaggle được đo ở nhiệm vụ D.

## Tái lập phép đo

Để tái lập đúng quy trình gốc, dùng script tại `fa07f23`. Phiên bản hiện tại đối chiếu tất cả các cột theo thứ tự dòng và dừng nếu dữ liệu khác nhau. Trước 9 lượt đo mỗi truy vấn trên từng bản, script chạy thêm một lượt `EXPLAIN ANALYZE` để làm nóng. Lượt này được loại khỏi trung vị và tệp kế hoạch.

Trong hai database mới, nạp `schema.sql` của từng commit. Sau đó nạp cùng `src/main/resources/db/seed.sql` và file SQL tạo bằng lệnh dưới đây. Chạy từ thư mục gốc checkout.

```sh
python scripts/generate-bulk-data.py --seed 2026 -o bulk-data.sql
python scripts/explain-bench/measure.py --plans plans-local.txt
```

Lệnh thứ hai mặc định dùng hai container `byteme-bench-before` và `byteme-bench-after`, mỗi container có database `bench`. Với MySQL local dùng cho thử nghiệm, đặt tên hai database là `bench_before` và `bench_after`, rồi thêm `--mysql-port` với cổng TCP của instance thử nghiệm. [SQL và kế hoạch gốc](task-b-explain.txt)

Khi MySQL local yêu cầu mật khẩu, thêm `--mysql-port 3306 --mysql-config /path/to/bench.cnf` vào lệnh đo và thay cổng theo máy. Dùng tệp cấu hình MySQL riêng bên ngoài repository với mục `[client]` chứa `user` và `password`. Nếu bỏ qua `--mysql-config`, script dùng tài khoản `root` và cấu hình mặc định của MySQL client.

## Đếm truy vấn SQL của trang đơn

`OrderIntegrationTest.orderListLoadsItemsOfTheWholePageInOneQuery` chuẩn bị 21 đơn khớp bộ lọc, kiểm tra trang trả đúng 20 đơn và mỗi đơn có dòng món. Bộ đếm Hibernate xác nhận 3 câu SQL. Test đã qua khi chạy với MySQL local 8.4.2 bằng bản sao tạm của test thay cấu hình kết nối Testcontainers. Bản trong nhánh vẫn sử dụng Testcontainers.

## Kết quả truy vấn

| Truy vấn | Trước type / key / rows ước tính | Sau type / key / rows ước tính | Trước (ms) | Sau (ms) |
|---|---|---|---:|---:|
| Menu, không lọc danh mục | `index` / `PRIMARY` / 1995 | `index` / `PRIMARY` / 1971 | 2.18 | 2.34 |
| Menu, danh mục 2 | `ref` / `fk_foods_category` / 357 | `ref` / `idx_foods_category_status` / 319 | 0.93 | 0.78 |
| Tìm kiếm phở | `index` / `PRIMARY` / 1995 | `fulltext` / `idx_foods_search` / 1 (filesort) | 4.41 | 0.25 |
| Tìm kiếm gà | `index` / `PRIMARY` / 1995 | `fulltext` / `idx_foods_search` / 1 (filesort) | 4.21 | 3.04 |
| Tìm kiếm cơm tấm | `index` / `PRIMARY` / 1995 | `fulltext` / `idx_foods_search` / 1 (filesort) | 4.41 | 0.33 |
| Đơn của khách | `ref` / `fk_orders_user` / 9 (filesort) | `ref` / `idx_orders_user_created` / 9 | 0.11 | 0.12 |
| Hàng chờ nhân viên | `ALL` / `NULL` / 197926 (filesort) | `index` / `idx_orders_created` / 105 | 204.00 | 0.62 |
| Đếm đơn của khách | `ref` / `fk_orders_user` / 9 | `ref` / `idx_orders_user_created` / 9 | 0.09 | 0.10 |
| Đếm hàng chờ | `ALL` / `NULL` / 197926 | `range` / `idx_orders_status_created` / 37532 | 115.00 | 88.10 |

MySQL chọn FULLTEXT cho ba từ khóa. Truy vấn hàng chờ nhân viên chuyển từ quét bảng và filesort sang đọc theo index thời gian. Menu không lọc danh mục vẫn đọc theo khóa chính.
