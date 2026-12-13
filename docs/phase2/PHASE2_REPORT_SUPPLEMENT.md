# Chương bổ sung báo cáo học thuật: Giai đoạn 2 (Phase 2 Supplement)

> [!NOTE]
- **Ghi chú về cấu trúc tài liệu gốc:** Trong kho lưu trữ hiện tại **không tồn tại tệp báo cáo học thuật Pha 1 định dạng `.docx`, `.tex` hoặc `.pdf`**; toàn bộ tài liệu Pha 1 được lưu dưới dạng Markdown gồm [`docs/architecture-single-restaurant.md`](../architecture-single-restaurant.md), [`docs/database-design.md`](../database-design.md), [`docs/Project KTPM.md`](<../Project KTPM.md>), [`docs/security-report.md`](../security-report.md) và [`README.md`](../../README.md).
> Tài liệu này được biên soạn dưới dạng **chương bổ sung độc lập (Add-on Chapter)** để ghép nối trực tiếp vào cuối báo cáo đồ án Pha 1 mà không chỉnh sửa hay làm sai lệch các tài liệu Pha 1 đã đóng băng.

---

## Chương X: Nâng cấp độ tin cậy đồng thời, quản trị schema và tối ưu truy vấn (Phase 2)

### X.1. Động lực và các hạn chế Pha 1 cần khắc phục
Ở Pha 1, hệ thống ByteMe đã hoàn thiện 18 use case (`UC01` đến `UC18`) trên kiến trúc phân tầng `Package-by-Layer` với độ chính xác nghiệp vụ khi thực thi tuần tự. Tuy nhiên, tài liệu Pha 1 và kết quả thực nghiệm trên MySQL 8.4 (`Phase1ConcurrencyProbe.java`, `B0` đến `B7`) đã chỉ ra các điểm yếu khi vận hành đồng thời và ở quy mô dữ liệu lớn:
1. **Lỗ hổng tranh chấp tồn kho & deadlock (`OD-01`):** `FoodService.reserveStock()` kiểm tra và trừ `stock_quantity` trong bộ nhớ JVM mà không có `@Version` hay câu lệnh cập nhật nguyên tử; khi hai giao dịch checkout cùng chèn `order_items` (đặt FK S-Lock trên `foods`) rồi mới flush `UPDATE foods` (xin X-Lock), InnoDB phát sinh chu trình nâng cấp khóa dẫn đến **Deadlock Error 1213**. Khi hai giỏ hàng chứa các món theo thứ tự đảo ngược (`C07`), tỷ lệ deadlock trên mẫu kiểm thử đạt 5/5 lượt.
2. **Tranh chấp giỏ hàng & Double Checkout (`OD-03`):** `CartService` thực hiện đọc, sửa và ghi trong bộ nhớ không khóa tuần tự, gây mất cập nhật (`C10`: 5 luồng `+1` từ `1` chỉ còn `2`), xung đột khóa duy nhất `uq_carts_user` khi tạo giỏ lần đầu, và deadlock khi hai yêu cầu `POST /api/orders` chạy song song (`C02`).
3. **Tranh chấp chuyển trạng thái đơn & ghi đè tồn kho Admin (`OD-02`, `OD-04`):** Hai yêu cầu hủy đơn đồng thời (`C03`) hoặc `confirm()` đua với `cancel()` (`C04`) cùng vượt qua kiểm tra trạng thái trên JVM; Admin cập nhật `stockQuantity` từ biểu mẫu cũ (`C05`) ghi đè mất lượt bán vừa checkout.
4. **Truy vấn N+1 trên `GET /api/orders` (`IMP-09`) & Quản trị Schema (`OD-05`):** Tải danh sách 5 đơn hàng làm phát sinh **16 MySQL `Questions`**; tệp `schema.sql` dùng `CREATE TABLE IF NOT EXISTS` không hỗ trợ nâng cấp schema có phiên bản trên dữ liệu cũ.

### X.2. Các quyết định kiến trúc cốt lõi (`ADR-001` đến `ADR-004`)
Để xử lý dứt điểm mà vẫn giữ nguyên 18 endpoint và quy tắc ArchUnit (tầng `..service..` không phụ thuộc `jakarta.persistence`, `org.hibernate` hay `JpaRepository.flush`), Pha 2 áp dụng 4 nhóm giải pháp chính:

1. **Cập nhật nguyên tử & Đồng bộ L1 Cache chọn lọc (`ADR-001`):**
   - Bổ sung `@Version` (`BIGINT NOT NULL DEFAULT 0`) cho `Food`, `Order`, `CartItem`.
   - `FoodRepositoryImpl` thực thi `decrementStockAtomic` (`WHERE id = :id AND status = 'ACTIVE' AND stock_quantity >= :qty`, tăng `version = version + 1`) và `incrementStockAtomic`, luôn gọi `PersistenceContextSync.refreshIfManaged` kể cả khi `updated == 0`. Khi trừ kho thất bại (`updated == 0`), `FoodService.reserveStock()` dùng `FoodRepository.findByIdForUpdate(id)` để chẩn đoán chính xác `409 FOOD_UNAVAILABLE` nếu món vừa bị ngừng bán (`C11`) thay vì đọc snapshot MVCC cũ.
   - `PersistenceContextSync.refreshIfManaged` làm mới đúng thực thể bị cập nhật trực tiếp trong Hibernate `PersistenceContext`, tránh dùng `em.clear()` gây mất trạng thái quản lý của `Cart`, `Order`, `User`.
2. **Khóa neo người dùng (`User Row Lock Anchor`) & Đồ thị khóa DAG (`ADR-001`):**
   - `UserRepository.lockIdForUpdate(userId)` (`SELECT ... FOR UPDATE`) luôn là câu lệnh SQL đầu tiên trong giao dịch ghi giỏ hàng (`CartService`) và `OrderService.create()` (qua `getItemsForCheckout`). Thiết kế này bảo đảm dưới mức cô lập `REPEATABLE READ` của InnoDB, mọi giao dịch trên cùng tài khoản thiết lập snapshot sau khi nhận khóa.
   - Toàn hệ thống tuân thủ đồ thị khóa không chu trình: `users(userId) -> orders(orderId) -> foods(foodId ASC) -> orders/order_items (insert)`. Checkout và hoàn kho luôn xử lý danh sách món theo `foodId ASC`, nhưng vẫn giữ nguyên thứ tự món trong giỏ khi trả về `OrderDto.items`.
   - Chuyển trạng thái đơn hàng dùng `OrderRepositoryImpl` (`cancelOrderAtomic`, `confirmOrderAtomic`, `advanceStatusAtomic`) kiểm tra đồng thời `status` và `version`, dựng DTO qua `OrderDto.withTransition(...)` và chỉ cho phép `releaseStock` khi `affectedRows == 1`.
3. **Hợp đồng `ETag` / `If-Match` cho Admin (`ADR-002`):**
   - `FoodController` trả header `ETag: "<version>"` và `FoodDto.version` trên `GET /api/foods/{id}`, `POST /api/foods`, `PUT /api/foods/{id}` và `DELETE /api/foods/{id}`; cho phép `ADMIN` có JWT hợp lệ đọc cả món `INACTIVE` trên `GET /api/foods/{id}`. `FoodService.updateFood` và `deleteFood` khóa dòng bằng `findByIdForUpdate` và xả qua `saveChanges` (`saveAndFlush`) để `ETag` mới được trả ngay sau thao tác.
   - Mọi yêu cầu `PUT /api/foods/{id}` (kể cả khi chỉ sửa metadata và bỏ qua `stockQuantity`) đều bắt buộc truyền `If-Match` hoặc `expectedVersion`; thiếu trả `428 VERSION_PRECONDITION_REQUIRED`, lệch version trả `409 CONCURRENCY_CONFLICT`. Khi `stockQuantity == null`, giá trị tồn kho hiện tại trong cơ sở dữ liệu vẫn được giữ nguyên.
4. **Flyway Migration, Guard nâng cấp, Two-Stage Fetching, gia cố xác thực và truy vết (`ADR-003`, `ADR-004`):**
   - Flyway (`V1__init_baseline_schema.sql` + `V2__phase2_concurrency_and_constraints.sql`) kết hợp `spring.jpa.hibernate.ddl-auto: validate` và [`Phase1BaselineValidator`](../../src/main/java/org/example/platform/config/Phase1BaselineValidator.java) (`BEFORE_BASELINE` xác minh đúng 7 bảng Pha 1, các cột bắt buộc, chưa có `version` và 0 vi phạm dữ liệu preflight) bổ sung 3 cột `version`, 5 ràng buộc `CHECK` (`stock_quantity >= 0`, `price > 0.00`, `cart_items.quantity > 0`, `order_items.quantity > 0`, `unit_price >= 0.00`), và 3 composite index (`idx_foods_status_cat_id`, `idx_orders_user_status_created`, `idx_orders_status_type_created`), kèm quy trình rollback thủ công `U2__phase2_rollback_manual.sql` (khôi phục `fk_orders_user` trước khi xóa `idx_orders_user_status_created` để tránh `ERROR 1553`).
   - `OrderRepository.findPage` tách 2 bước: `findPageIds` (`Pageable` trên khóa chính `id`) và `findAllWithItemsByIds` (`LEFT JOIN FETCH o.items` không phân trang), cố định số truy vấn ở mức $\le 3$ câu SQL và loại bỏ cảnh báo `HHH000104`.
   - `CorrelationIdFilter` gắn `X-Correlation-Id` vào HTTP header và SLF4J MDC; `LoginIpFilter` và `LoginRateLimiter` giới hạn tốc độ đăng ký theo IP (`30` yêu cầu/900s); `AuthJsonAdvice` giới hạn kích thước JSON xác thực ở `16384` byte (`413`); `GlobalErrors` phân loại chính xác mã lỗi SQL `22xxx` (`400`), `23xxx`/`3819` (`409 CONFLICT`), khóa lạc quan (`409 CONCURRENCY_CONFLICT`), `1213`/`1205` (`409 CONCURRENT_UPDATE`) và lỗi nội bộ (`500`) mà không lộ SQL thô hay PII.
   - Phạm vi `Idempotency-Key` (`IMP-13`) được giữ ở trạng thái `DEFERRED` (tài liệu hóa giới hạn retry `EMPTY_CART` trong `openapi.yaml`); `application.yml` giữ cấu hình mặc định của Spring Boot (HikariCP `10`, Tomcat `200`, BCrypt cost `10`), riêng biến môi trường benchmark dùng HikariCP `50`.

### X.3. Tổng kết kết quả kiểm chứng và đối chiếu hiệu năng
- **Kiểm thử tự động Maven (`.\mvnw.cmd -B test`):** **123/123 PASS** trên 14 lớp test (0 fail, 0 error, 0 skip), bao gồm `ArchitectureTest` (5/5), `DatabaseMigrationAndQueryTests` (7/7 gồm cả rollback `U2`) và `ConcurrencyCorrectnessTests` (`C01` đến `C13`: 13/13 trên MySQL 8.4 Testcontainers).
- **Kiểm thử Black-box và Harness:** `scripts/test-endpoints.py` trên Docker Compose đạt **211/211 PASS** (`0` fail, `cleanupVerified=True`); `scripts/test_reset_database.py` đạt **7/7 OK**.
- **Đo SQL N+1 cục bộ (`GET /api/orders?page=0&size=20`, mốc `155f971`):** Net `Com_select` / request = **3.00** (Net `Questions` / request = **8.00**, giảm một nửa so với 16 `Questions` ở Pha 1).
- **Benchmark cục bộ (`B0` đến `B7`, thuộc artifact `155f971`):**
  - Toàn bộ kịch bản đọc và hỗn hợp đạt yêu cầu (`B1`: 1,984.77 RPS; `B2`: 1,607.73 RPS; `B5`: 744.58 RPS; `B7`: 1,256.27 RPS với 0% lỗi).
  - Trong `B6` (đợt conservation audit riêng 20 VUs/40s sau `reset-db.sql`, 6,325 requests): **166 đơn `201 Created`**, **2,992 `409`**, **3 `400 EMPTY_CART`**, **0 lỗi `5xx`**, tồn kho 5 món `14..18` bảo toàn chính xác (`total_orders = 174`, `neg_stock_count = 0`).
  - Trong `B4`, độ trễ P95 tăng có chủ đích từ `18.29ms` lên `133.51ms` do `OD-03` tuần tự hóa 100 VUs dùng chung 3 tài khoản trên khóa `users` (tỷ lệ lỗi 2.78% phát sinh từ việc `b4_cart.js` cục bộ chọn ngẫu nhiên món 12 đang `INACTIVE`).

### X.4. Kết quả Kaggle CPU ngày 09/12/2026

Trong lần [đối chứng Kaggle ngày 09/12/2026](../../kaggle/results/phase2-final-kaggle/README.md), hai pha dùng chung máy Intel Xeon 4 vCPU và MySQL 8.0.46.

- **B5** giảm từ 7 xuống 3 SELECT/request. RPS tăng từ 487.34 lên 515.56, P95 giảm từ 118.22 xuống 101.16 ms.
- **B4** giảm từ 1 request lỗi xuống 0, nhưng P95 tăng từ 102.84 lên 623.75 ms khi tối đa 100 VU dùng chung 3 tài khoản.
- **B6** giảm từ 22 phản hồi 5xx xuống 0 và từ 186 đơn thành công xuống 156. Tồn cuối cộng số suất đã bán ở Pha 1 là 286, cao hơn tồn đầu 11 suất. Pha 2 khớp đủ 275 suất và ghi nhận 15 phản hồi 400, 1,841 phản hồi 409. Script không phân loại nguyên nhân trong nội dung phản hồi.
