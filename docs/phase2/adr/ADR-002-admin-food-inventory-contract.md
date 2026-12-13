# ADR-002: Hợp đồng cập nhật món và kiểm soát tồn kho của Admin (`PUT /api/foods/{id}`)

## 1. Title & Metadata

| Thuộc tính | Giá trị |
| :--- | :--- |
| **Mã ADR** | `ADR-002` |
| **Tiêu đề** | Hợp đồng Cập nhật Món ăn & Bảo vệ Tồn kho trước Ghi đè Cũ của Admin (`PUT /api/foods/{id}`) |
| **Tác giả / Vai trò** | Principal Software Architect & Independent Senior Reviewer |
| **Ngày tạo** | `2026-11-16` |
| **Trạng thái** | `AMENDED` (Chốt `OD-02` tại G0; hiệu chỉnh thành precondition thống nhất và quyền `ADMIN` đọc món `INACTIVE` tại Mục 10) |
| **Quyết định liên quan** | `OD-02` |
| **Nhiệm vụ Backlog** | `IMP-06`, `IMP-08` |
| **Thành phần chính** | `Food.java`, `FoodDto.java`, `FoodRequest.java`, `FoodService.java`, `FoodController.java`, `openapi.yaml`, `scripts/test-endpoints.py` |

---

## 2. Context (Ngữ cảnh & Vấn đề)

Hiện trạng `PUT /api/foods/{id}` (`FoodController.updateFood` tại `src/main/java/org/example/controller/FoodController.java#L43-L46` và `FoodService.updateFood` tại `src/main/java/org/example/service/FoodService.java#L75-L93`) nhận `FoodRequest` (`src/main/java/org/example/dto/FoodRequest.java`) với trường `Integer stockQuantity` tùy chọn (khi `null` sẽ giữ nguyên tồn kho hiện tại; khi khác `null` sẽ gán đè giá trị tuyệt đối `food.setStockQuantity(request.stockQuantity())`).

Thực nghiệm `C05` trong `docs/phase2/concurrency-baseline-report.md` và phân tích tĩnh cho thấy **hai dạng race condition khác biệt rõ rệt** khi Admin cập nhật món:

1. **Xung đột giao dịch đồng thời (Concurrent Transaction Overwrite):**
   Giao dịch `updateFood` đọc `Food` trong DB, và trong lúc giao dịch chưa commit, một giao dịch checkout trừ kho hoặc hủy đơn hoàn kho commit trước. Không có `@Version` trên `Food`, Hibernate thực hiện blind `UPDATE foods SET stock_quantity = ...` làm mất cập nhật vừa commit.
2. **Ghi đè từ dữ liệu form cũ của Client (Stale Client Form Overwrite):**
   Admin mở trang chỉnh sửa món (gọi `GET /api/foods/{id}` thấy `stockQuantity = 20`), suy nghĩ trong vài phút; trong khoảng thời gian đó khách hàng đặt 5 suất (DB giảm còn `stockQuantity = 15`). Khi Admin bấm Lưu gửi `PUT /api/foods/{id}` với `stockQuantity = 20` (hoặc `25`), đây là một **HTTP request mới và transaction mới tách biệt**. Nếu chỉ có `@Version` đọc từ DB ở đầu `updateFood` mà không có version từ client, Hibernate sẽ đọc `stockQuantity = 15` cùng version mới nhất rồi ghi đè thành `20` mà không phát hiện ra màn hình của Admin đã cũ!

Ngoài ra, tồn tại bài toán tương thích:
- `FoodServiceTest#updateWithoutStockOrStatusKeepsCurrentValues` (`src/test/java/org/example/FoodServiceTest.java#L42-L53`) và `scripts/test-endpoints.py` (dòng 226: `Update without optional stock`) gửi `PUT /api/foods/{id}` **không có `stockQuantity`** để chỉ sửa tên/giá/mô tả mà vẫn giữ nguyên tồn kho.
- Ngược lại, `scripts/test-endpoints.py` dòng 224 và 228 gửi `secondary_body` có `stockQuantity: 20`. Nếu cho phép gửi `stockQuantity != null` mà không bắt buộc kiểm tra version (chỉ ghi log `WARN` như bản đề xuất sơ bộ trong spec), lỗ hổng ghi đè mù tồn kho vẫn còn nguyên.

---

## 3. Options Considered (Các phương án xem xét)

- **Phương án A: Chỉ thêm `@Version` trên Entity `Food` (không đổi DTO/Header):**
  Bảo vệ được giao dịch DB chồng chéo, nhưng không phát hiện được lỗi **stale client form** giữa lúc Admin mở màn hình và lúc bấm Lưu.
- **Phương án B: Thêm `expectedVersion` tùy chọn cho mọi trường hợp (kể cả khi `stockQuantity != null`, chỉ log `WARN` nếu thiếu):**
  Vẫn cho phép client ghi đè mù tồn kho khi bỏ qua `expectedVersion`, không khép kín được bất biến `INV-01`/`INV-02` và phát hiện `F-05`.
- **Phương án C: Chính sách Nghiêm ngặt 2 Chế độ (`@Version` + Precondition Bắt buộc khi Sửa Tồn kho, Tương thích Ngược khi Sửa Metadata) (Được chọn):**
  - Thêm `@Version` trên `Food`; trả `version` trong `FoodDto` và header `ETag`.
  - Nhận precondition từ `FoodRequest.expectedVersion` (JSON) **hoặc** HTTP header `If-Match`.
  - Khi `stockQuantity != null` (Admin gán tồn kho tuyệt đối): **BẮT BUỘC** có precondition (`expectedVersion` hoặc `If-Match`); nếu thiếu trả HTTP `428 PRECONDITION_REQUIRED` (`VERSION_PRECONDITION_REQUIRED`); nếu sai lệch trả HTTP `409 CONFLICT` (`CONCURRENCY_CONFLICT`).
  - Khi `stockQuantity == null` (Admin chỉ sửa thông tin món, không chạm tồn kho): giữ nguyên `food.stockQuantity`; nếu client có gửi `expectedVersion`/`If-Match` thì vẫn kiểm tra và trả `409` nếu lệch; nếu không gửi thì `@Version` vẫn bảo vệ trước giao dịch đồng thời trong DB.
- **Phương án D: Tách endpoint điều chỉnh delta `POST /api/foods/{id}/stock-adjustments` và xóa `stockQuantity` khỏi `PUT /api/foods/{id}`:**
  Phá vỡ hợp đồng API UC07 của Pha 1 (`PUT /api/foods/{id}` sửa món/giá/tồn kho), không phù hợp nguyên tắc bảo toàn 18 endpoints của Pha 2.

---

## 4. Trade-off Analysis (Phân tích đánh đổi)

| Tiêu chí | Phương án A (`@Version` thuần) | Phương án B (`expectedVersion` luôn tùy chọn) | Phương án C (Bắt buộc khi `stockQuantity != null`) | Phương án D (Tách endpoint delta) |
| :--- | :---: | :---: | :---: | :---: |
| **Chống stale client form khi sửa kho** | Không | Một phần (bỏ sót nếu client không gửi) | **Chặn theo precondition bắt buộc** | Có |
| **Chống giao dịch DB đồng thời** | Có | Có | **Có (cả `@Version` + atomic `version+1` từ `ADR-001`)** | Có |
| **Giữ 18 endpoints UC01 đến UC18 Pha 1** | Có | Có | **Có** | Không (breaking UC07) |
| **Giữ tương thích test sửa metadata (`stockQuantity == null`)** | Có | Có | **Có** | Cần sửa hết luồng |
| **Chi phí cập nhật client/OpenAPI** | Thấp | Trung bình | Trung bình (cần truyền `expectedVersion`/`If-Match` khi sửa kho) | Cao |

Phương án C giải quyết trọn vẹn cả hai lớp lỗi (giao dịch đồng thời và stale form) mà không phá vỡ luồng chỉnh sửa thông tin món (tên, giá, mô tả, ảnh, trạng thái) vốn không đụng vào tồn kho.

---

## 5. Decision (Quyết định được chọn)

Chốt phê duyệt `OD-02` theo **Phương án C**:

1. **Thực thể & Phiên bản hóa (`Food.java`):**
   - Bổ sung trường `@Version` (kiểu `Long`, cột `version` `NOT NULL DEFAULT 0` theo `ADR-003`) vào `org.example.entity.Food`.
   - Kết hợp với `ADR-001`, mọi câu lệnh SQL trực tiếp (`reserveStock`, `releaseStock`, soft-delete) đều tăng `version = version + 1`. Do đó mọi biến động tồn kho do checkout/hủy đơn đều làm tăng `version`, khiến bất kỳ giao dịch hoặc form cũ nào của Admin đều bị phát hiện.

2. **Hợp đồng DTO, Constructor Tương thích Ngược & HTTP Headers:**
   - **`FoodDto`** (`src/main/java/org/example/dto/FoodDto.java`):
     - Bổ sung trường `Long version` (tổng 9 thành phần, cập nhật `FoodDto.fromEntity(Food)` để map `food.getVersion()`).
     - Cung cấp **canonical/convenience constructor 8 tham số** (giữ chữ ký cũ `(Long id, Long categoryId, String name, String description, BigDecimal price, String imageUrl, Integer stockQuantity, String status)` gán `version = null`) để các caller trong unit test cũ (như `OrderServiceTest#food` dòng 64) tiếp tục biên dịch nguyên vẹn.
   - **`FoodRequest`** (`src/main/java/org/example/dto/FoodRequest.java`):
     - Bổ sung trường tùy chọn `@Min(value = 0, ...) Long expectedVersion`.
     - Cung cấp **convenience constructor 7 tham số** (giữ chữ ký cũ không có `expectedVersion`, gán `expectedVersion = null`) để các caller trong unit test cũ (như `FoodServiceTest#request` dòng 28) tiếp tục biên dịch nguyên vẹn.
   - **HTTP Headers (`FoodController.java`):**
     - Các phản hồi đơn thực thể (`GET /api/foods/{id}`, `POST /api/foods`, `PUT /api/foods/{id}`) đính kèm header `ETag` phản ánh `version` hiện tại (ví dụ `"<version>"` khi `version != null`).
     - `PUT /api/foods/{id}` nhận thêm `@RequestHeader(value = "If-Match", required = false) String ifMatch` bên cạnh `request.expectedVersion()`. Phân tích `If-Match` chuẩn HTTP (hỗ trợ `"3"`, `W/"3"`, hoặc `3`; nếu sai định dạng trả `400 VALIDATION_ERROR`; nếu cả `If-Match` và `expectedVersion` cùng được gửi nhưng khác giá trị nhau trả `400 VALIDATION_ERROR`).

3. **Quy tắc kiểm tra phiên bản trong `FoodService.updateFood`:**
   - **Trường hợp 1 (`request.stockQuantity() != null`, Admin đặt tồn kho tuyệt đối):**
     - **BẮT BUỘC** có `effectiveExpectedVersion` (từ `expectedVersion` hoặc `If-Match`).
     - Nếu thiếu cả hai $\to$ ném ngoại lệ nghiệp vụ ánh xạ thành **HTTP `428 PRECONDITION_REQUIRED`** với `ApiError.code = "VERSION_PRECONDITION_REQUIRED"`.
     - Nếu có nhưng `!Objects.equals(food.getVersion(), effectiveExpectedVersion)` $\to$ ném `BusinessException.conflict("CONCURRENCY_CONFLICT", ...)` (**HTTP `409 CONFLICT`**).
     - Nếu khớp $\to$ khóa dòng bằng `FoodRepository.findByIdForUpdate(id)`, cập nhật `stockQuantity` và các trường khác rồi xả đồng bộ qua `FoodRepository.saveChanges(food)` (`saveAndFlush`) để `@Version` tăng ngay trong response `PUT` (header `ETag` và body `version` phản ánh chính xác phiên bản mới cho lần `PUT` nối tiếp) đồng thời chặn checkout/cancel chen ngang trước commit (`OptimisticLockingFailureException` / lock wait $\to$ HTTP `409 CONCURRENCY_CONFLICT` / `CONCURRENT_UPDATE`).
   - **Trường hợp 2 (`request.stockQuantity() == null`, Admin chỉ sửa thông tin món, không thay đổi tồn kho):**
     - Giữ nguyên `food.getStockQuantity()` hiện tại; khóa dòng `findByIdForUpdate(id)` và xả qua `saveChanges(food)` (tương tự `deleteFood` dùng `findByIdForUpdate` + `saveChanges`) để vừa đồng bộ version/ETag ngay trên response vừa tránh xung đột `@Version` giả với cập nhật cùng bản ghi.
     - Nếu client **có** gửi `effectiveExpectedVersion` và không khớp với `food.getVersion()` $\to$ trả **HTTP `409 CONCURRENCY_CONFLICT`**.
     - Nếu client không gửi `expectedVersion`/`If-Match` $\to$ cho phép cập nhật metadata, và `@Version` cùng khóa dòng tiếp tục bảo vệ tính nhất quán khi có giao dịch đồng thời.

4. **Kiểm tra phân quyền & validation giữ nguyên thứ tự:**
   - Security filter vẫn chặn `401`/`403` trước khi vào `FoodController` (`FoodCartSecurityTest` dòng 61 đến 75).
   - Bean Validation `@Valid` trên `FoodRequest` vẫn chạy và trả `400 VALIDATION_ERROR` trước khi vào `FoodService` (`FoodCartSecurityTest` dòng 108 đến 142).

---

## 6. Consequences (Hệ quả)

### 6.1. Tác động tích cực
- Loại bỏ tình trạng ghi đè mù tồn kho (`C05` / `F-05`) dù phát sinh từ giao dịch đồng thời hay từ màn hình Admin mở lâu.
- Không phá vỡ các caller chỉ cập nhật metadata món (`stockQuantity == null`), giữ nguyên test Java cũ biên dịch sạch nhờ convenience constructors.
- Hỗ trợ chuẩn REST tiêu chuẩn (`ETag` / `If-Match` / `428 Precondition Required` / `409 Conflict`) song song với `expectedVersion` trong JSON payload cho thuận tiện client SPA/k6.

### 6.2. Tác động bắt buộc phải cập nhật
- **`src/main/resources/static/openapi.yaml` (`IMP-08`):** Cập nhật schema `FoodDto` (thêm `version`), `FoodRequest` (thêm `expectedVersion`), tham số header `If-Match`, response header `ETag`, và các response `409`/`428` cho `PUT /api/foods/{id}`.
- **`scripts/test-endpoints.py` (`IMP-06`/`IMP-08`):** Tại dòng 224 (`Admin updates food`) và dòng 228 (`Restore isolated food fixture stock`) đang gửi `secondary_body` có `"stockQuantity": 20` mà chưa có version precondition; cần cập nhật script lấy `version` (từ `POST`/`GET` hoặc `ETag`) và truyền `expectedVersion` hoặc `If-Match`, đồng thời bổ sung ca kiểm tra thiếu precondition với `stockQuantity != null` nhận `428` và sai version nhận `409`. Dòng 226 (`Update without optional stock` với `stockQuantity` bị lược bỏ) tiếp tục chạy bình thường và nhận `200`.
- **`BusinessException.java` / `GlobalErrors.java`:** Bổ sung `BusinessException.Type.PRECONDITION_REQUIRED` (hoặc ngoại lệ/handler chuyên biệt) ánh xạ sang HTTP `428`.

### 6.3. Các file bị ảnh hưởng
- `src/main/java/org/example/entity/Food.java`
- `src/main/java/org/example/dto/FoodDto.java`, `FoodRequest.java`
- `src/main/java/org/example/controller/FoodController.java`
- `src/main/java/org/example/service/FoodService.java`
- `src/main/java/org/example/common/BusinessException.java`, `GlobalErrors.java`
- `src/main/resources/static/openapi.yaml`
- `scripts/test-endpoints.py`
- `src/test/java/org/example/FoodServiceTest.java`, `FoodCartSecurityTest.java`, `ConcurrencyCorrectnessTests.java`

---

## 7. Rollback Plan (Kế hoạch hoàn tác)

1. Nếu client hoặc bài kiểm thử tự động bên ngoài gặp bất tương thích với HTTP `428` khi `stockQuantity != null`:
   - Có thể tạm thời khôi phục commit `IMP-06` hoặc bổ sung feature flag cấu hình (nếu cần) tại tầng `FoodService`; tuy nhiên **không được** tắt `@Version` trên `Food` để bảo vệ giao dịch DB đồng thời.
2. Convenience constructors trên `FoodDto` và `FoodRequest` đảm bảo quá trình hoàn tác không gây vỡ chữ ký biên dịch ở các test Java khác.
3. Khôi phục `openapi.yaml` và `scripts/test-endpoints.py` đồng bộ cùng commit hoàn tác code.

---

## 8. Related Requirements (Yêu cầu & Bất biến liên quan)

- **Yêu cầu Pha 2:** `REQ-P0-04` (Chuẩn hóa hợp đồng cập nhật món & tồn kho của Admin), `REQ-P0-05` (Xử lý lỗi đồng thời).
- **Bất biến nghiệp vụ:** `INV-01` ($stock \ge 0$), `INV-02` (No Overselling / Bảo toàn tồn kho khi Admin chỉnh sửa), `INV-08` (RBAC chỉ ADMIN sửa món), `INV-09` (Snapshot đơn hàng cũ không bị ảnh hưởng khi Admin sửa tên/giá món).
- **Design Contract:** `DC-02: Unified Writer Protocol for Food`.

---

## 9. Verification Strategy (Chiến lược kiểm chứng)

1. **Unit & WebMvc Tests:**
   - `FoodServiceTest`: cập nhật thêm test cho (a) `stockQuantity != null` thiếu `expectedVersion` $\to$ `428 VERSION_PRECONDITION_REQUIRED`; (b) `stockQuantity != null` với `expectedVersion` khớp $\to$ thành công; (c) `expectedVersion` lệch $\to$ `409 CONCURRENCY_CONFLICT`; (d) `stockQuantity == null` không có `expectedVersion` $\to$ thành công và giữ nguyên `stockQuantity`; (e) `stockQuantity == null` có `expectedVersion` lệch $\to$ `409`.
   - `FoodCartSecurityTest`: kiểm thử `@WebMvcTest` header `ETag` trả về, phân tích header `If-Match` (hợp lệ, sai format `400`, xung đột `If-Match` vs `expectedVersion` `400`), và mã HTTP `428` / `409`.
2. **Integration & Concurrency Tests (`ConcurrencyCorrectnessTests`: `TC-14`, `TC-15`):**
   - `TC-14`: Admin đọc `version=v`, khách hàng checkout trừ kho thành công (tăng `version` lên `v+1`), Admin gửi `PUT` với `stockQuantity` và `expectedVersion=v` $\to$ bị chặn `409 CONCURRENCY_CONFLICT`, tồn kho không bị ghi đè mất lượt bán; sau đó Admin đọc lại `version=v+1` và cập nhật lại thành công.
   - `TC-15`: Admin soft-delete (`DELETE /api/foods/{id}`) đồng thời với checkout $\to$ tuân thủ đúng thứ tự commit và tăng `version`.
3. **End-to-End API Script:**
   - Chạy `python3 -X utf8 scripts/test-endpoints.py` trên stack Docker Compose sau khi cập nhật script và `openapi.yaml` để xác nhận toàn bộ luồng `Food` đạt `PASS`.

---

## 10. Hiệu chỉnh hợp đồng sau kiểm toán kỹ thuật

Sau khi rà soát thực tế các kịch bản cạnh tranh trên `FoodController` và `FoodService`, hợp đồng `ADR-002` được hiệu chỉnh thống nhất theo bốn điểm sau:

1. **Quyền đọc món `INACTIVE` cho `ADMIN` (`GET /api/foods/{id}`):**
   - Trước hiệu chỉnh, `GET /api/foods/{id}` trả `404 FOOD_NOT_FOUND` đối với món `INACTIVE` cho mọi vai trò, khiến `ADMIN` không thể đọc `version` và `ETag` mới nhất để nhập kho và mở bán lại.
   - Sau hiệu chỉnh, `FoodController.getFoodById` kiểm tra `@AuthenticationPrincipal AuthenticatedUser`. Khi `ADMIN` mang Bearer JWT hợp lệ, endpoint gọi `FoodService.getFoodByIdForAdmin(id)` và trả `200 OK` kèm `ETag` ngay cả với món `INACTIVE`. Khách ẩn danh, `CUSTOMER` và `EMPLOYEE` vẫn nhận `404 FOOD_NOT_FOUND`; `GET /api/foods` và `GET /api/foods/search` tiếp tục chỉ trả món `ACTIVE`.

2. **Chính sách precondition thống nhất cho mọi `PUT /api/foods/{id}`:**
   - Nhận định cũ ở Mục 3 và Mục 5 rằng "nếu không gửi precondition khi `stockQuantity == null` thì `@Version` và `findByIdForUpdate` vẫn bảo vệ trước ghi đè cũ" là không chính xác cho hai HTTP request nối tiếp: `findByIdForUpdate` khóa và đọc `version` mới nhất từ DB rồi mới cập nhật, nên một form mở lâu có thể ghi đè giá/tên mới hoặc phục sinh món đã bị `DELETE` nếu bỏ qua precondition.
   - Vì vậy, `FoodService.updateFood` áp dụng bắt buộc `expectedVersion` hoặc `If-Match` cho toàn bộ `PUT /api/foods/{id}`, bất kể `stockQuantity` có được gửi hay không (`428 VERSION_PRECONDITION_REQUIRED` nếu thiếu, `409 CONCURRENCY_CONFLICT` nếu lệch). Khi `stockQuantity == null`, giá trị tồn kho hiện tại trong DB vẫn được giữ nguyên.

3. **Hỗ trợ `ETag` và `If-Match` tùy chọn trên `DELETE /api/foods/{id}`:**
   - `FoodService.deleteFood` trả về `FoodDto` sau khi chuyển `INACTIVE` và xả đồng bộ (`saveChanges`) để `FoodController.deleteFood` gắn header `ETag` trên `204 No Content`. Nếu client gửi thêm header `If-Match` khi ngừng bán món, phiên bản không khớp sẽ bị từ chối với `409 CONCURRENCY_CONFLICT`.

4. **Kiểm chứng bổ sung (`ConcurrencyCorrectnessTests` `C12` đến `C13`, `FoodServiceTest`, `FoodCartSecurityTest`):**
   - Bổ sung kiểm chứng trên MySQL 8.4 cho luồng `ADMIN` đọc món `INACTIVE` và mở bán lại, từ chối cập nhật metadata thiếu hoặc sai version, hai `ADMIN` sửa metadata đồng thời, `PUT` metadata đua với `PUT` tồn kho, và `PUT` cũ không thể phục sinh món đã `DELETE`.

---

## 10. Ghi chú đối chiếu mã nguồn `HEAD`

- Trong `FoodService.updateFood`, luồng thực thi gọi `findFoodForUpdate(id)` để khóa dòng trước khi kiểm tra precondition và cập nhật thực thể.
- Kịch bản `scripts/test-endpoints.py` (ghi nhận tại `c3f7ec2`) kiểm tra `ADMIN` đọc món `INACTIVE` cùng `ETag` trên `GET`/`PUT`/`DELETE`, nhưng chưa kiểm tra header `ETag` trên `POST /api/foods`; `DELETE /api/foods/{id}` giữ đúng quyết định hỗ trợ `If-Match` tùy chọn và không ép `428` khi thiếu header.
