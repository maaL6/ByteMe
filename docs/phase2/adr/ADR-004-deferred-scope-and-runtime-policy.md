# ADR-004: Phạm vi trì hoãn (`Idempotency-Key`) và chính sách cấu hình runtime (`IMP-13`, `IMP-14`)

## 1. Title & Metadata

| Thuộc tính | Giá trị |
| :--- | :--- |
| **Mã ADR** | `ADR-004` |
| **Tiêu đề** | Trì hoãn `Idempotency-Key` cho Checkout, Minh bạch Hóa Giới hạn Retry `EMPTY_CART` và Chính sách Tinh chỉnh Runtime Dựa trên Bằng chứng |
| **Tác giả / Vai trò** | Principal Software Architect & Independent Senior Reviewer |
| **Ngày tạo** | `2026-11-16` |
| **Trạng thái** | `DEFERRED` (`OD-06` / `IMP-13`); `CONDITIONAL / PENDING_EVIDENCE` (`IMP-14`) |
| **Quyết định liên quan** | `OD-06`, `IMP-13`, `IMP-14` |
| **Thành phần chính** | `OrderService.java`, `OrderController.java`, `openapi.yaml`, `application.yml` |

---

## 2. Context (Ngữ cảnh & Vấn đề)

1. **Giới hạn của hành vi retry `EMPTY_CART` tại `POST /api/orders` (`OD-06`, `IMP-13`, `F-12`):**
   - Trong `OrderService.create()` (`src/main/java/org/example/service/OrderService.java#L34-L68`), giỏ hàng được đọc, trừ kho, lưu đơn hàng và gọi `cartService.clearCart(customerId)` trong cùng một `@Transactional`.
   - Trong thử nghiệm `C09` (`docs/phase2/concurrency-baseline-report.md`), khi giả lập mạng timeout sau khi request checkout lần 1 đã commit ở server và client gửi lại `POST /api/orders`, request thứ 2 thấy giỏ đã rỗng và nhận về HTTP `400 BAD_REQUEST` với `code = "EMPTY_CART"`.
   - Một số ghi nhận sơ bộ trước đây từng gán nhãn hiện tượng này là "idempotency an toàn". Điều này **không chính xác về mặt kiến trúc**: `EMPTY_CART` chỉ ngăn trùng đơn khi và chỉ khi giỏ hàng của khách đang tiếp tục rỗng; đây **không phải** cơ chế idempotency thực sự vì client không nhận lại được `OrderDto` của đơn hàng đã tạo (`201 Created` replay), không phân biệt được đơn đã tạo hay giỏ vốn rỗng nếu không gọi `GET /api/orders`, và nếu khách thêm một món mới vào giỏ rồi mới bấm retry thì hệ thống vẫn tạo đơn hàng thứ hai.
   - Tuy nhiên, việc xây dựng hoàn chỉnh `Idempotency-Key` đòi hỏi bảng `idempotency_records`, ràng buộc khóa `(user_id, idempotency_key)`, payload fingerprint hash (phát hiện tái sử dụng key khác payload), xử lý trạng thái in-flight khi 2 request đến cùng lúc, lưu trữ/serialize snapshot response `OrderDto`, và cơ chế dọn dẹp TTL.

2. **Áp lực tinh chỉnh Tomcat / HikariCP / JVM (`IMP-14`, `F-14`):**
   - Trong `src/main/resources/application.yml`, `spring.jpa.open-in-view: false` **đã được cấu hình sẵn từ Pha 1** (`#L19`), nên không tính đây là đóng góp mới của Pha 2.
   - `application.yml` hiện không ghi đè `server.tomcat.threads.max` hay `spring.datasource.hikari.maximum-pool-size` (theo `docs/phase2/00-handoff.md#L387`, cấu hình benchmark lịch sử trên Kaggle dùng `50 connections / 200 max threads` và `-Xms2g -Xmx6g`).
   - [Baseline Pha 1 trên máy local](../performance-baseline-report.md) ghi nhận B3 đạt 63.50 RPS, P50 62.28 ms. Đây là độ trễ của cả request đăng nhập trên máy local.
   - **Ghi chú đối chiếu ngày 09/12/2026.** Trên [Kaggle CPU](../../../kaggle/results/phase2-final-kaggle/README.md), B3 đạt 21.80 RPS ở Pha 1 và 21.72 RPS ở Pha 2 với BCrypt cost 10. B0 vượt ngưỡng P95 ở cả hai pha. Dữ liệu hiện có chưa tách được chi phí BCrypt, thời gian chờ kết nối và thời gian chờ luồng. Giữ quyết định IMP-14 và áp dụng các tiêu chí đo ở phần sau trước khi tinh chỉnh.
   - Nếu áp đặt ngay các con số "tỷ lệ vàng" theo suy đoán (ví dụ Tomcat `40`, Hikari `12`, heap `6GB`) trước khi sửa xong lỗi concurrency P0 và tối ưu read path P1, nhóm phát triển không thể cô lập tác động (`ablation`) và có nguy cơ tự gây nghẽn mới.

---

## 3. Options Considered (Các phương án xem xét)

### 3.1. Cho `Idempotency-Key` (`OD-06` / `IMP-13`)
- **Phương án I1: Triển khai đầy đủ `Idempotency-Key` ngay trong đợt code P0:**
  Thêm bảng `idempotency_records`, filter/interceptor hoặc logic trong `OrderService.create` lưu payload hash + response JSON + TTL.
- **Phương án I2: Trì hoãn (`DEFERRED`) sang sau khi toàn bộ hạng mục P0 MUST-HAVE qua cổng G2; minh bạch hóa giới hạn trong OpenAPI (Được chọn):**
  Giữ nguyên cơ chế `EMPTY_CART` hiện có kết hợp với Lock Anchor trên `users` (`ADR-001` giúp loại bỏ double checkout đồng thời `C02`), đồng thời ghi rõ giới hạn retry trong `openapi.yaml`.

### 3.2. Cho Cấu hình Runtime Tomcat / HikariCP (`IMP-14`)
- **Phương án T1: Đổi ngay `application.yml` sang cấu hình giả định (ví dụ Hikari `12`, Tomcat `40`):**
  Thiếu bằng chứng thực nghiệm sau sửa lỗi P0/P1, trộn lẫn thay đổi code với thay đổi runtime.
- **Phương án T2: Giữ nguyên cấu hình hiện tại (`CONDITIONAL / PENDING_EVIDENCE`), chỉ mở sweep khi profiling sau triển khai có bằng chứng nghẽn (Được chọn):**
  Hoàn thành `IMP-01` đến `IMP-12` trước, sau đó dùng Spring Boot Actuator (`hikaricp.connections.pending`, `acquire`, `tomcat.threads.busy`), JFR và MySQL metrics để quyết định có cần điều chỉnh hay không.

---

## 4. Trade-off Analysis (Phân tích đánh đổi)

| Quyết định | Lợi ích khi chọn | Rủi ro / Hạn chế chấp nhận |
| :--- | :--- | :--- |
| **`I2`: Trì hoãn `Idempotency-Key` (`OD-06`)** | Tập trung 100% nguồn lực kỹ thuật và kiểm thử vào các lỗi mất dữ liệu nghiêm trọng mức P0 (`Food`, `Cart`, `Order`, `GlobalErrors`, Flyway); không làm phình schema và logic lưu trữ response JSON. | Nếu client gặp network timeout sau khi server đã commit và người dùng kịp thêm món mới trước khi retry, một đơn mới vẫn được tạo. Được giảm thiểu bằng tài liệu hướng dẫn client gọi `GET /api/orders` để đối soát trước. |
| **`T2`: Giữ mặc định Tomcat/Hikari (`IMP-14`)** | Bảo đảm tính khoa học cho **Ablation Study (`P2-10` / `IMP-15`)**: tách biệt được tác động của sửa concurrency + loại bỏ N+1 (`IMP-09`) khỏi tác động của runtime tuning; tránh cắt giảm pool tùy tiện gây `ConnectionTimeout` giả tạo dưới tải hỗn hợp. | Có thể chưa phải cấu hình kết nối tối ưu cho mọi tải nếu sau khi sửa `IMP-09` xuất hiện tranh chấp pool ở workload `B6`/`B7`; rủi ro này được xử lý bằng điều kiện mở lại sweep ở bước sau. |

---

## 5. Decision (Quyết định được chọn)

### 5.1. `OD-06` & `IMP-13`: Trạng thái `DEFERRED`
1. **Không triển khai `Idempotency-Key` và bảng `idempotency_records` trong giai đoạn P0/P1 hiện tại.**
2. **Làm rõ hợp đồng hiện tại trong `src/main/resources/static/openapi.yaml` (`IMP-08`):**
   - Tài liệu hóa trung thực cho endpoint `POST /api/orders` rằng API hiện tại **không hỗ trợ header `Idempotency-Key`**.
   - Ghi rõ hành vi thực tế:
     - Hai yêu cầu `POST /api/orders` gửi *đồng thời* trên cùng giỏ hàng được tuần tự hóa qua Lock Anchor trên `users` (`ADR-001`): chỉ một đơn được tạo (`201 Created`), yêu cầu sau nhận `400 EMPTY_CART`.
     - Khi client gửi lại yêu cầu sau lỗi mạng/timeout, phản hồi `400 EMPTY_CART` chỉ ngăn trùng đơn khi giỏ hàng còn trống và **không phải idempotent replay**. Client bắt buộc gọi `GET /api/orders` để kiểm tra xem đơn hàng đã được tạo thành công trước đó hay chưa trước khi thao tác thêm món mới vào giỏ hoặc đặt lại.
3. **Điều kiện kích hoạt lại (`Re-entry Trigger`):**
   `IMP-13` chỉ được xem xét mở lại thành một ADR bổ sung **sau khi** toàn bộ các task P0 (`IMP-01`..`IMP-08`, `IMP-12`) đã vượt qua đầy đủ các cổng kiểm thử hồi quy và `ConcurrencyCorrectnessTests`.

### 5.2. `IMP-14`: Trạng thái `CONDITIONAL / PENDING_EVIDENCE`
1. **Giữ nguyên cấu hình mặc định trong `src/main/resources/application.yml`:**
   - Không thay đổi cấu hình Tomcat/HikariCP trong giai đoạn triển khai P0/P1.
   - Bảo toàn `spring.jpa.open-in-view: false` (đã có từ Pha 1) và giữ nguyên độ phức tạp băm mật khẩu BCrypt cost factor 10 (`INV` bảo mật, không hạ cost để tăng RPS).
2. **Tiêu chí bằng chứng để kích hoạt tinh chỉnh (`IMP-14`):**
   Chỉ thực hiện parameter sweep (thử từng biến độc lập: Hikari `maximum-pool-size`, Tomcat `threads.max`, giữ cố định workload và phần cứng) **khi và chỉ khi** dữ liệu profiling sau `IMP-12` cho thấy một trong các dấu hiệu định lượng sau:
   - `hikaricp.connections.pending > 0` kéo dài hoặc thời gian `hikaricp.connections.acquire` P95 tăng bất thường do tranh chấp pool; hoặc
   - `tomcat.threads.busy` bão hòa hoặc context-switch CPU tăng cao dù CPU chưa cạn kiệt bởi BCrypt; hoặc
   - MySQL lock waits / thread thrashing gia tăng do độ đồng thời kết nối vượt quá khả năng xử lý của 4 vCPU trên Kaggle.
3. **Mọi thay đổi thông số runtime (nếu được kích hoạt) phải đi kèm báo cáo trước/sau (sweep table)** chứng minh tác động trên cùng workload chuẩn (`B1`, `B5`, `B6`, `B7`).

---

## 6. Consequences (Hệ quả)

- **Tích cực:** Phạm vi Pha 2 giữ được trọng tâm sắc nét vào tính đúng đắn giao dịch (`P0`) và tối ưu đường đọc dựa trên bằng chứng (`P1`); quy trình thí nghiệm đối chứng (`ablation`) giữa Pha 1 và Pha 2 không bị nhiễu bởi các biến tuning chưa kiểm chứng.
- **Tiêu cực / Giới hạn đã biết:** Client của `POST /api/orders` chưa có response replay tự động qua `Idempotency-Key` và phải dựa vào đối soát `GET /api/orders` khi mất kết nối giữa chừng; cấu hình thread/pool giữ nguyên trạng cho đến khi có dữ liệu profiling sau triển khai.

---

## 7. Rollback Plan (Kế hoạch hoàn tác)

- Với `OD-06` (`DEFERRED`): Không có thay đổi code hay schema cần hoàn tác; nếu sau này kích hoạt `IMP-13`, cần ban hành ADR mới định nghĩa rõ schema `idempotency_records`, payload hash, TTL và replay semantics.
- Với `IMP-14` (`CONDITIONAL`): Nếu trong bước khảo sát sau `IMP-12` có thử nghiệm đổi tham số Tomcat/Hikari trong cấu hình benchmark mà làm giảm thông lượng hoặc tăng `ConnectionTimeout`, hoàn tác ngay về các giá trị mặc định ban đầu đã ghi nhận trong `baseline-manifest.md`.

---

## 8. Related Requirements (Yêu cầu & Bất biến liên quan)

- **Yêu cầu & Backlog:** `OD-06`, `IMP-08` (tài liệu OpenAPI trung thực), `IMP-13` (COULD - Deferred), `IMP-14` (COULD - Conditional), `IMP-15` (Benchmark & Ablation Study trên Kaggle CPU).
- **Bất biến & Nguyên tắc:** Quy tắc 9 (`00-handoff.md`: độ đúng đắn > throughput, không hạ BCrypt cost), `INV-07` (Single Checkout per Cart Snapshot).

---

## 9. Verification Strategy (Chiến lược kiểm chứng)

1. **Cho `OD-06` (`TC-23`):**
   - Kiểm tra `ConcurrencyCorrectnessTests` / `OrderIntegrationTest`: mô phỏng checkout lần 1 thành công, retry `POST /api/orders` lần 2 trên cùng giỏ $\to$ nhận `400 EMPTY_CART`, tổng số đơn trong DB là `1`, tồn kho chỉ bị trừ 1 lần.
   - Rà soát `src/main/resources/static/openapi.yaml` xác nhận đã ghi rõ giới hạn không có `Idempotency-Key` và khuyến cáo đối soát qua `GET /api/orders`.
2. **Cho `IMP-14`:**
   - Sau `IMP-12`, thu thập Actuator metrics (`hikaricp.*`, `tomcat.*`), JFR và MySQL metrics trên baseline mới.
   - Nếu không có bằng chứng nghẽn pool/thread, ghi nhận kết luận giữ nguyên cấu hình mặc định kèm số liệu đo làm bằng chứng tại báo cáo cuối kỳ; nếu có bằng chứng nghẽn, thực hiện sweep từng biến và lưu đủ manifest/CSV trước khi giữ cấu hình mới.
