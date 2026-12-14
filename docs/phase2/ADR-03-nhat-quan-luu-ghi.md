# ADR-03 — Nhất quán luồng ghi (Người 3, mũi E)

## Vấn đề

Tài liệu kiến trúc (`docs/architecture-single-restaurant.md`, mục "Giới hạn phase 1") ghi 5 lỗi đồng thời trên code pha 1:

1. Checkout đồng thời bán vượt kho (lost update trên `foods.stock_quantity`).
2. Hai yêu cầu hủy cùng một đơn cùng lúc có thể hoàn kho hai lần.
3. Admin sửa món cùng lúc với checkout có thể ghi đè tồn kho (lost update trên `Food`).
4. Khách thêm món trong lúc checkout có thể mất món đó khỏi giỏ mà không vào đơn.
5. Checkout đồng thời cùng một món dễ deadlock; client nhận `409 CONCURRENT_UPDATE`.

Lần đo pha 1 chỉ từ k6: 0% request lỗi, nhưng P95 luồng xem thực đơn 8,56 s — chậm gấp 17 lần ngưỡng 500 ms. Mục tiêu pha 2: mỗi cải tiến phải có số trước/sau trên cùng cấu hình Kaggle CPU (4 vCPU, 30 GB RAM), đúng đề bài `docs/2026.md`.

## Nguyên nhân (dẫn chứng từ code)

| Lỗi | Nguyên nhân | File |
| --- | --- | --- |
| E1 | `reserveStock` đọc tồn kho, kiểm tra, rồi ghi `stock - quantity` trong Java — không khóa, hai transaction cùng đọc giá trị cũ rồi cùng ghi | `service/FoodService.java` |
| E2 | `moveTo(CANCELLED)` hoàn kho cho mọi chuyển trạng thái thành `CANCELLED` mà không kiểm tra đơn đã bị đổi trạng thái bởi tác thao khác | `service/OrderService.java` |
| E3 | `Food` không có cột phiên bản; `updateFood`/`deleteFood` ghi đè theo chiều cuối cùng thắng | `entity/Food.java` |
| E4 | `addToCart` và `getItemsForCheckout` đọc giỏ mà không khóa; hai tác thao tác cùng người dùng trộn lẫn trên cùng persistence context | `service/CartService.java`, `repository/CartRepository.java` |
| E5 | Trừ kho qua dirty-check của JPA chỉ flush khi commit, sau khi `order_items` đã chèn (khóa S do FK) → tuần tự khóa không đảm bảo, dễ deadlock | `service/OrderService.java` |

## Quy tắc phân tầng tuân theo

ArchUnit (`ArchitectureTest.java`): service chỉ gọi phương thức khai báo trong repository; không import Spring Web, Spring Data, JDBC, JPA, Hibernate. Do đó mọi truy vấn khóa/flush được gói vào repository (`FoodRepository`, `OrderRepository`, `CartRepository`); service không Spring Data.

## Giải pháp đã áp dụng

**E1 — Trừ kho nguyên tại theo thứ tự (sửa lost update + deadlock):**
- `FoodRepository.findByIdForUpdate`: `SELECT ... FOR UPDATE` — khóa X hàng món, giữ đến khi commit.
- `FoodService.reserveStock`: kiểm tra `status = 'ACTIVE'` và `stock >= quantity` trong khoá, trừ kho, rồi `saveChanges` flush ngay.
- `OrderService.create`: duyệt giỏ theo **mã món tăng dần**, trừ kho và flush ngay trước khi chèn `order_items`. Vì transaction đã giữ X trên các hàng món, khóa S do FK của `order_items` không còn tranh chấp → không deadlock. Tổng số bán luôn ≤ tồn kho.

**E2 — Hủy đơn có điều kiện:**
- `OrderRepository.cancelIf`: `UPDATE orders SET status='CANCELLED', cancelled_at=?, updated_at=? WHERE id=? AND status IN (PENDING, CONFIRMED, PROCESSING)`.
- Chỉ hoàn kho khi đúng 1 dòng bị ảnh hưởng; yêu cầu kia nhận `409 INVALID_ORDER_TRANSITION`. Khách chỉ hủy đơn `PENDING` (giữ nguyên quy tắc phase 1).

**E3 — @Version trên Food:**
- Thêm cột `version` (`INT NOT NULL DEFAULT 0`) vào `foods` (`schema.sql` + script migration `db/migration/V2__phase2_consistency.sql`).
- Sửa/trùng bản ghi khi phiên bản cũ → Hibernate ném `OptimisticLockingFailureException` → `GlobalErrors` trả `409 CONCURRENT_UPDATE`.

**E4 — Khóa giỏ khi checkout/thêm món:**
- `CartRepository.findByUserIdForUpdate`: `SELECT ... FOR UPDATE` trên hàng giỏ.
- `getItemsForCheckout`, `addToCart`, `updateCartItem`, `removeCartItem` đều dùng `findByUserIdForUpdate` → thêm đồng thời và checkout cùng người dùng được tuần tự hóa; món không bị mất. `findByUserId` giữ join fetch (tránh N+1) dùng cho xem giỏ chỉ đọc.

**Tinh chỉnh runtime (đo riêng sau):**
- `spring.threads.virtual.enabled=true` (Java 21), Hikari `maximum-pool-size=50` (MySQL cùng máy 4 vCPU).

## Phương án đã loại

| Phương án | Lý do loại |
| --- | --- |
| TTL ngắn (2–5 s) cho cache tồn kho | Chấp nhận tồn kho hiển thị hơi cũ, nhưng **không** ngăn bán vượt kho: checkout vẫn phải kiểm tra lại trong DB. Nếu Người 2 bật Caffeine cache, tồn kho chỉ là thông tin hiển thị; nguồn sự thật vẫn là DB, và cache bị xóa trong `reserveStock`/`releaseStock`. |
| `@Lock(PESSIMISTIC_WRITE)` khi đọc đơn để chống hoàn hai lần | Hoạt động, nhưng conditional `UPDATE orders ... WHERE status IN (...)` nhẹ hơn (không cần SELECT trước) và tự serialize hai yêu cầu hủy trên cùng hàng đơn. |
| Giảm BCrypt cost / thử nghiệm cache thực đơn | Thuộc mũi C/N2, không nằm trong phạm nhất quán luồng ghi này. |

## Cách đo (fail trên phase1-final, pass sau khi sửa)

Môi trường: Testcontainers MySQL 8.4 + `db/schema.sql` + `db/seed.sql` (xem `AbstractIntegrationTest`). Các test dưới `src/test/java/org/example/consistency/`:

1. `StockConcurrencyTest` — 60 luồng mua 1 món còn 50 suất: đúng 50 đơn thành công, 10 đơn `INSUFFICIENT_STOCK`, tồn kho 0, không lỗi 500/deadlock. (E1, E5)
2. `CancelConcurrencyTest` — 2 luồng hủy cùng 1 đơn `PENDING`: 1 thành công, 1 nhận 409, tồn kho hoàn đúng 1 lần. (E2)
3. `FoodVersionConcurrencyTest` — 2 luồng admin sửa cùng món: 1 thành công, 1 nhận xung đột phiên bản, tồn kho áp dụng đúng 1 lần. (E3)
4. `CartCheckoutConcurrencyTest` — 40 vòng: luồng checkout song song với luồng thêm món; số lượng trong đơn + còn lại trong giỏ luôn bằng 2. (E4)

Trên nhánh `phase1-final` (tag gắn tại commit đầu pha 2) các test trên phải **fail**; sau khi sửa phải **pass**. Mỗi cấu hình đo trên Kaggle chạy 3 lần, lấy trung vị.

## Báo cáo trước/sau (điền sau khi chạy k6CheckoutContention trên Kaggle)

| Cải tiến | Mã | P95 checkout (ms) trước | P95 checkout (ms) sau | Lỗi checkout (%) trước | Lỗi checkout (%) sau | Lý do kỹ thuật |
| --- | --- | --- | --- | --- | --- | --- |
| Trừ kho nguyên tại + khóa tuần tự | E1/E5 | | | | | Không bán vượt kho, không deadlock |
| Hủy đơn có điều kiện | E2 | | | | | Không hoàn kho hai lần |
| @Version trên Food | E3 | | | | | Admin sửa mất → 409 CONCURRENT_UPDATE |
| Khóa giỏ khi checkout | E4 | | | | | Món không bị mất giữa thêm giỏ và checkout |

Kết quả thô: `kaggle/results/phase2-consistency/`.

## Ràng buộc

- Giữ nguyên quy tắc ArchUnit; không import Spring Data/JPA vào service.
- Không đổi BCrypt cost 10 (bảo mật) — thuộc mũi N4.
- Schema thay đổi đi kèm script migration; trên Kaggle upload cùng phiên bản jar/schema/seed.
