# ByteMe · Đối chứng Pha 1 và Pha 2 trên Kaggle CPU

**Lần chạy ngày 09/12/2026.** Pha 2 giảm số câu SELECT khi đọc danh sách đơn từ 7 xuống 3 mỗi request và bảo toàn đủ 275 suất khi đặt hàng đồng thời. Chi phí rõ nhất xuất hiện khi nhiều người dùng ảo cùng sửa ba giỏ hàng. P95 của B4 tăng từ 102.84 lên 623.75 ms.

## Nguồn và môi trường đo

[Notebook](../../script/byteme_kaggle_benchmark.ipynb) chạy lần lượt hai JAR trên cùng máy. [Manifest](kaggle_environment_manifest.json) ghi nhận môi trường lúc 07:58:32 UTC ngày 09/12/2026. Hai cột Pha 1 và Pha 2 bên dưới đều lấy từ lần chạy này. [Kết quả Pha 1 lịch sử](../phase1-baseline/README.md) và [kết quả local](../../../docs/phase2/benchmarks-local/all_results.json) được lưu riêng.

| Thành phần | Cấu hình chung |
|---|---|
| Phần cứng | 4 vCPU Intel Xeon 2.20 GHz, RAM khoảng 31.35 GiB |
| Hệ điều hành và công cụ | Ubuntu 24.04.5 LTS, MySQL 8.0.46, OpenJDK 21.0.13.1, k6 v0.56.0 |
| Ứng dụng | JVM `-Xms2g -Xmx6g`, HikariCP tối đa 50 kết nối, Tomcat tối đa 200 luồng, `open-in-view=false`, BCrypt cost 10 |
| Đăng nhập | Notebook đặt giới hạn theo IP và email lên 1,000,000 lượt mỗi 900 giây để đo tải. Cần đánh giá riêng chính sách giới hạn mặc định. |

Manifest định danh bản chạy bằng SHA-256. Dữ liệu lưu trong thư mục này chưa xác định commit nguồn hay phiên bản notebook trên Kaggle.

| Tệp | SHA-256 |
|---|---|
| `application-phase1.jar` | `135a165187c86ec2371b7b0cc275e88813fee76bdf7ba1f6207a67011fbb8caf` |
| `application-phase2.jar` | `8baffb3546996e9b0c99efd978a3389e4d06c8421e409330f1f7378de28f46a8` |

## Kết quả B0–B7

Mỗi ô ghi **Pha 1 → Pha 2**. RPS đếm mọi HTTP request trong kịch bản mỗi giây. P95 là thời gian mà 95% request hoàn tất trong khoảng đó hoặc nhanh hơn. Bảng lấy từ [JSON tổng hợp](kaggle_benchmark_summary.json), làm tròn đến hai chữ số, riêng tỷ lệ lỗi B4 giữ bốn chữ số để thấy một request lỗi. [CSV](kaggle_comparison.csv) có thêm tổng số request và độ trễ lớn nhất.

| Kịch bản | RPS | P50 (ms) | P95 (ms) | P99 (ms) | HTTP lỗi (%) | Mã thoát k6 |
|---|---:|---:|---:|---:|---:|---:|
| B0 · Tải lịch sử | 99.50 → 98.08 | 1058.56 → 1036.36 | 8677.39 → 9075.08 | 10551.75 → 10619.13 | 0.00 → 0.00 | 99 → 99 |
| B1 · Thực đơn | 1110.98 → 897.96 | 39.01 → 56.99 | 168.27 → 229.24 | 295.30 → 391.74 | 0.00 → 0.00 | 99 → 99 |
| B2 · Tìm kiếm | 1175.53 → 1062.41 | 14.44 → 18.58 | 86.64 → 114.20 | 118.40 → 152.43 | 0.00 → 0.00 | 0 → 0 |
| B3 · Đăng nhập | 21.80 → 21.72 | 221.38 → 218.44 | 597.80 → 610.18 | 640.76 → 672.23 | 0.00 → 0.00 | 0 → 0 |
| B4 · Giỏ hàng | 479.64 → 188.47 | 38.77 → 108.30 | 102.84 → 623.75 | 137.76 → 738.10 | 0.0035 → 0.0000 | 0 → 99 |
| B5 · Danh sách đơn | 487.34 → 515.56 | 24.04 → 20.99 | 118.22 → 101.16 | 150.18 → 131.41 | 0.00 → 0.00 | 0 → 0 |
| B6 · Đặt đơn | 142.90 → 99.66 | 16.05 → 39.59 | 37.54 → 99.16 | 49.41 → 125.57 | 46.85 → 46.09 | 0 → 0 |
| B7 · Tải hỗn hợp | 382.03 → 369.60 | 83.51 → 84.06 | 486.48 → 715.81 | 2607.03 → 2312.39 | 0.00 → 0.00 | 99 → 0 |

![RPS và P95 của tám kịch bản](kaggle_rps_p95_comparison.png)

### Đọc kết quả k6

Theo [các kịch bản k6](../../script/benchmarks/), mã 99 cho biết có ngưỡng bị vượt. Pha 2 đạt 4 trong 7 kịch bản có ngưỡng (B2, B3, B5, B7). B3 chỉ đặt ngưỡng tỷ lệ lỗi. B6 không đặt ngưỡng nên cần xem số đơn, trạng thái HTTP và kiểm toán kho.

- **B0 và B1** đều vượt ngưỡng P95 ở cả hai pha. Giới hạn lần lượt là 500 và 100 ms. B0 có một lần đăng nhập trong mỗi vòng bốn request. B1 chỉ đọc thực đơn.
- **B4** dùng tối đa 100 VU chia sẻ 3 tài khoản, đọc giỏ hoặc thêm một trong 17 món đang bán. [Pha 1](phase1_B4_k6.txt) có 1 request lỗi trên 28,933, ở bước thêm món. [Pha 2](phase2_B4_k6.txt) có 0 lỗi trên 11,366 request nhưng vượt cả ngưỡng P95 (300 ms) và P99 (600 ms).
- **B7** không gồm checkout. Pha 2 đạt ngưỡng P99 dưới 2,500 ms trong khi Pha 1 vượt ngưỡng này. P95 vẫn tăng và RPS giảm.

## B5 · Truy vấn và phân trang

Trong phép đo SQL riêng gồm 20 request sau khi làm nóng, mỗi trang trả 5 đơn. `Com_select` giảm từ 7 xuống 3 mỗi request (giảm 57.1%), `Questions` giảm từ 12 xuống 8. Cả hai pha đạt 5/5 kiểm tra về tổng số đơn, trang không trùng, thứ tự thời gian, quyền sở hữu và chi tiết món. Khi đo tải, RPS tăng 5.8% và P95 giảm 14.4%.

## B6 · Đặt đơn đồng thời và bảo toàn tồn kho

[Kịch bản B6](../../script/benchmarks/b6_checkout.js) chạy 40 giây, tối đa 20 VU chia sẻ 3 tài khoản. Mỗi vòng gửi một yêu cầu thêm món rồi một yêu cầu đặt đơn. Bảng sau tách riêng phản hồi đặt đơn khỏi tổng số HTTP request.

| Chỉ số | [Pha 1](phase1_B6_k6.txt) | [Pha 2](phase2_B6_k6.txt) |
|---|---:|---:|
| Tổng HTTP request, gồm cả đăng nhập ban đầu | 5,759 | 4,027 |
| Lượt đặt đơn | 2,878 | 2,012 |
| HTTP 201 | 186 | 156 |
| Đơn thành công/giây theo thời lượng notebook ghi nhận | 4.604 | 3.851 |
| HTTP 409 | 2,666 | 1,841 |
| HTTP 400 | 4 | 15 |
| HTTP 5xx | 22 | 0 |
| Số lần chờ khóa dòng InnoDB | 519 | 3,181 |
| Tổng thời gian chờ khóa dòng (ms) | 7,961 | 103,378 |
| Số đơn trong DB sau chạy, gồm 8 đơn mẫu | 194 | 164 |

Pha 2 có 1,856/4,027 request bị k6 tính vào `http_req_failed` (46.09%), đúng bằng 1,841 phản hồi 409 cộng 15 phản hồi 400. Hai kiểm tra của script chấp nhận 201, 400 và 409 nên cả 4,024 lượt kiểm tra đều đạt. Script gộp theo HTTP status. Các tên bộ đếm `checkout_deadlocks` và `checkout_empty_cart_400` chưa đủ để xác định deadlock, giỏ rỗng hay nguyên nhân cụ thể của từng lỗi.

### Đối soát theo món

Với từng món, tồn cuối cộng số suất trong các đơn mới phải bằng tồn đầu. Cả hai pha đều không có tồn âm, nhưng chỉ Pha 2 khớp cả 5 món.

| Món | Tồn đầu | Pha 1 · tồn cuối + đã bán | Pha 2 · tồn cuối + đã bán |
|---|---:|---:|---:|
| 14 | 80 | 41 + 42 = 83 | 42 + 38 = 80 |
| 15 | 30 | 0 + 31 = 31 | 0 + 30 = 30 |
| 16 | 45 | 5 + 42 = 47 | 14 + 31 = 45 |
| 17 | 70 | 29 + 45 = 74 | 30 + 40 = 70 |
| 18 | 50 | 2 + 49 = 51 | 16 + 34 = 50 |
| **Tổng** | **275** | **77 + 209 = 286** | **102 + 173 = 275** |

![Số truy vấn B5 và phân bố phản hồi B6](kaggle_b5_b6_correctness.png)

Notebook đặt tên hai cột là `400 EMPTY_CART` và `5xx Deadlock`. Khi trích dẫn hình gốc, dùng số phản hồi HTTP 400 và 5xx như trong bảng trên.

## Phạm vi kết luận

Đây là một lượt đối chứng trên cùng máy. B4 và B6 tập trung tải vào ba tài khoản. Kết quả cho thấy chi phí khi có tranh chấp cao, chưa cho biết độ trễ khi mỗi khách có tài khoản riêng. Bộ dữ liệu chưa có chuỗi đo CPU hay hàng đợi kết nối để xác định riêng ảnh hưởng của BCrypt, Tomcat và HikariCP.

Xem [hướng dẫn chạy lại](../../script/README.md) và [phương pháp đo](../../../docs/phase2/benchmark-methodology.md). Mỗi pha có tệp `phase{1,2}_B{0..7}_summary.json` và `phase{1,2}_B{0..7}_k6.txt` để đối chiếu từng kịch bản.
