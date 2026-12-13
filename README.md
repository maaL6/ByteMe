# ByteMe – Restaurant Ordering System

ByteMe là backend REST API đặt món cho một nhà hàng, hỗ trợ quản lý thực đơn, giỏ hàng và vòng đời đơn hàng cho ba vai trò tách biệt. Dự án giữ nguyên kiến trúc phân tầng và 18 endpoint từ Phase 1. Trọng tâm Phase 2 là xử lý tranh chấp đồng thời, chuẩn hóa migration cơ sở dữ liệu, tối ưu truy vấn đọc danh sách đơn và gia cố bảo mật xác thực.

## 1. Project Overview

Trong mô hình một nhà hàng đơn lẻ, khách ăn tại chỗ và khách đặt giao hàng cùng sử dụng chung một thực đơn và tồn kho món ăn theo ngày. Khi nhiều người dùng thao tác đồng thời, hệ thống cần ngăn bán vượt tồn kho, mất cập nhật giỏ hàng, hoàn kho trùng lặp và ghi đè dữ liệu quản trị.

Phạm vi hiện tại là dịch vụ backend API độc lập cho một cơ sở nhà hàng, không bao gồm giao diện người dùng. Hệ thống phân quyền chặt theo vai trò trên JWT `RS256` và không áp dụng kế thừa quyền:

- Khách chưa đăng nhập: tra cứu, tìm kiếm thực đơn đang mở bán và đăng ký tài khoản mới.
- `CUSTOMER`: quản lý giỏ hàng cá nhân, đặt đơn, xem và hủy đơn của mình khi còn ở trạng thái `PENDING`.
- `EMPLOYEE`: xem hàng đợi đơn toàn nhà hàng, xác nhận và cập nhật trạng thái xử lý đơn.
- `ADMIN`: tạo, sửa thông tin, điều chỉnh tồn kho và ngừng bán món trên thực đơn.

Hệ thống hỗ trợ hai hình thức đặt món: `DINE_IN` ăn tại bàn kèm số bàn với thanh toán `CASH` hoặc `BANK_TRANSFER`, và `DELIVERY` giao tận nơi kèm thông tin người nhận với thanh toán `COD` hoặc `BANK_TRANSFER`.

## 2. Core Features

Đối chiếu giữa [Project KTPM.md](docs/Project%20KTPM.md), bốn controller và [openapi.yaml](src/main/resources/static/openapi.yaml) xác nhận hệ thống triển khai đúng 18 use case tương ứng 18 endpoint:

| Nhóm chức năng | Actor | Trách nhiệm chính | Số endpoint |
| :--- | :--- | :--- | :---: |
| Authentication | Công khai | Đăng ký tài khoản `CUSTOMER` và đăng nhập cấp Bearer JWT `RS256`. | 2 |
| Food | Công khai, `ADMIN` | Tra cứu, tìm kiếm món `ACTIVE`; `ADMIN` tạo, cập nhật có kiểm soát phiên bản, xem món `INACTIVE` và xóa mềm. | 6 |
| Cart | `CUSTOMER` | Đọc giỏ hàng cá nhân, thêm, cộng dồn, sửa số lượng và xóa dòng món; giỏ không giữ chỗ tồn kho. | 4 |
| Order | `CUSTOMER`, `EMPLOYEE` | Đặt đơn nguyên tử từ giỏ hàng bằng giá server, xem danh sách phân trang, xác nhận, cập nhật trạng thái và hủy hoàn kho. | 6 |

## 3. Technology Stack

| Công nghệ | Phiên bản xác minh | Vai trò trong ByteMe |
| :--- | :--- | :--- |
| Java và Spring Boot | Java 21, Spring Boot 3.5.16 | Nền tảng ứng dụng web, validation, transaction và đóng gói JAR. |
| Spring Security và OAuth2 Resource Server | Theo BOM Spring Boot 3.5.16 | Xác thực stateless bằng JWT `RS256`, băm mật khẩu `BCrypt` và phân quyền theo vai trò. |
| Spring Data JPA và Hibernate | Theo BOM Spring Boot 3.5.16 | Ánh xạ 7 thực thể, khóa `@Version`, khóa bi quan và tắt `open-in-view`. |
| MySQL và Flyway | MySQL 8.4, Flyway theo BOM | Lưu trữ giao dịch InnoDB `REPEATABLE READ` và quản trị migration `V1`, `V2`. |
| SpringDoc OpenAPI | 2.8.17 | Phục vụ Swagger UI đọc trực tiếp đặc tả viết tay `/openapi.yaml`. |
| Docker, Compose và Maven Wrapper | Compose v2, Maven 3.9.11 | Đóng gói ảnh non-root JRE 21 và khởi chạy kèm MySQL 8.4. |
| Kiểm thử và đo tải | JUnit 5, Testcontainers, ArchUnit 1.4.1, k6 v0.56.0 | Kiểm thử đơn vị, kiến trúc, tích hợp trên MySQL thật và đo tải `B0` đến `B7`. |

## 4. System Architecture

ByteMe áp dụng kiến trúc phân tầng nguyên khối theo mô hình package-by-layer. Chiều phụ thuộc `controller` -> `service` -> `repository` và quy tắc tách tầng `service` khỏi Spring Web, JPA, Hibernate được kiểm tra tự động trong [ArchitectureTest.java](src/test/java/org/example/ArchitectureTest.java).

```mermaid
flowchart LR
    Client["Client / Swagger UI"] --> Corr["CorrelationIdFilter"]
    Corr --> Sec["Spring Security"]
    Sec --> Ctrl["Controller"]
    Ctrl --> Svc["Service"]
    Svc --> Repo["Repository"]
    Repo --> DB[("MySQL 8.4")]
```

- Bảo mật và truy vết: `CorrelationIdFilter` gắn `X-Correlation-Id`; `SecurityConfiguration` tách hai chuỗi lọc cho `LoginIpFilter` tại `/api/auth/*` và xác thực JWT `RS256` kèm phân quyền cho các API còn lại.
- `controller`: tiếp nhận HTTP/JSON, kiểm tra `@Valid`, xử lý `ETag` cùng `If-Match` và ánh xạ lỗi thống nhất qua `AuthErrors`, `GlobalErrors`.
- `service`: chứa quy tắc nghiệp vụ, ranh giới `@Transactional` và chuyển sang DTO bất biến trước khi đóng giao dịch vì `open-in-view` đã tắt.
- `repository`: đóng gói truy vấn JPQL, cập nhật SQL nguyên tử, khóa dòng bi quan và đồng bộ L1 cache qua `PersistenceContextSync`.

Cơ sở dữ liệu gồm 7 bảng nghiệp vụ trong [schema.sql](src/main/resources/db/schema.sql): `users`, `categories`, `foods`, `carts`, `cart_items`, `orders` và `order_items`. Quan hệ `users` và `carts` là 1-1 qua `uq_carts_user`; `order_items` chụp cứng tên và giá món lúc checkout nên tổng đơn luôn tính từ snapshot thay vì lưu cột dư trên `orders`. Bản [V2](src/main/resources/db/migration/V2__phase2_concurrency_and_constraints.sql) bổ sung cột `version`, 5 ràng buộc `CHECK` và 3 chỉ mục tổ hợp. Xem ERD nền tảng Phase 1 tại [database-design.md](docs/database-design.md).

Vòng đời đơn hàng được kiểm soát tại `OrderService.canMove`:

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> CONFIRMED : EMPLOYEE
    PENDING --> CANCELLED : CUSTOMER / EMPLOYEE
    CONFIRMED --> PROCESSING : EMPLOYEE
    CONFIRMED --> CANCELLED : EMPLOYEE
    PROCESSING --> COMPLETED : DINE_IN
    PROCESSING --> SHIPPING : DELIVERY
    PROCESSING --> CANCELLED : EMPLOYEE
    SHIPPING --> COMPLETED : DELIVERY
    COMPLETED --> [*]
    CANCELLED --> [*]
```

## 5. Phase 2 Improvements

| Vấn đề Phase 1 | Giải pháp Phase 2 | Bằng chứng trong source code |
| :--- | :--- | :--- |
| Bán vượt tồn kho và lost update khi nhiều khách checkout cùng món ở `C01`. | Trừ và hoàn tồn kho bằng câu SQL `UPDATE` nguyên tử có điều kiện `ACTIVE`, `stock_quantity >= :qty` và tăng `version`, kèm đồng bộ L1 cache có chọn lọc và chẩn đoán qua `findByIdForUpdate`. | [FoodRepositoryImpl.java](src/main/java/org/example/repository/FoodRepositoryImpl.java), [PersistenceContextSync.java](src/main/java/org/example/repository/PersistenceContextSync.java), [FoodService.java](src/main/java/org/example/service/FoodService.java): `reserveStock`, `releaseStock` |
| Mất cập nhật giỏ hàng ở `C10`, trùng khóa khi tạo giỏ đầu và double checkout ở `C02`. | Khóa bi quan dòng `users` bằng `SELECT ... FOR UPDATE` làm câu SQL đầu tiên của giao dịch ghi giỏ và checkout để tuần tự hóa theo từng tài khoản dưới `REPEATABLE READ`. | [UserRepository.java](src/main/java/org/example/repository/UserRepository.java): `lockIdForUpdate`, [CartService.java](src/main/java/org/example/service/CartService.java) |
| Deadlock AB-BA khi hai giỏ chứa cặp món theo thứ tự ngược nhau ở `C07`. | Sắp xếp `foodId` tăng dần trước khi trừ và hoàn kho để giữ thứ tự khóa nhất quán, vẫn bảo toàn thứ tự giỏ gốc trong `OrderDto.items`. | [OrderService.java](src/main/java/org/example/service/OrderService.java): `create`, `releaseOrderStockSorted` |
| Hủy đơn song song gây hoàn kho trùng ở `C03` hoặc confirm đua với cancel ở `C04`. | Thêm `@Version` cho `Order` và cập nhật trạng thái bằng JPQL có điều kiện kiểm tra trạng thái nguồn cùng phiên bản; chỉ hoàn kho khi `updated == 1` và giữ vết `confirmedBy`, `confirmedAt`. | [OrderRepositoryImpl.java](src/main/java/org/example/repository/OrderRepositoryImpl.java): `cancelOrderAtomic`, `confirmOrderAtomic`, `advanceStatusAtomic`, [OrderService.java](src/main/java/org/example/service/OrderService.java) |
| Admin lưu biểu mẫu cũ ghi đè tồn kho hoặc metadata ở `C05`, `C12`, `C13`. | Gắn `@Version` lên `Food`, trả `ETag` và bắt buộc `If-Match` hoặc `expectedVersion` trên mọi `PUT /api/foods/{id}` với lỗi `428` hoặc `409`; cho phép `ADMIN` đọc món `INACTIVE` để mở bán lại. | [Food.java](src/main/java/org/example/entity/Food.java), [FoodController.java](src/main/java/org/example/controller/FoodController.java), [FoodService.java](src/main/java/org/example/service/FoodService.java): `updateFood`, `deleteFood` |
| Truy vấn `N+1` trên `GET /api/orders` khi nạp trễ `Order.items`. | Truy vấn hai giai đoạn: lấy danh sách ID có `Pageable` trước rồi `LEFT JOIN FETCH o.items` theo `o.id IN :ids` không kèm `Pageable`, tránh cảnh báo `HHH000104`. | [OrderRepository.java](src/main/java/org/example/repository/OrderRepository.java): `findPageIds`, `findAllWithItemsByIds`, `findPage` |
| Thiếu quản trị nâng cấp schema và thiếu ràng buộc số học ở tầng cơ sở dữ liệu. | Tích hợp Flyway `V1` sang `V2` với `ddl-auto: validate`, callback `Phase1BaselineValidator` chặn DB lạ hoặc bẩn, 5 ràng buộc `CHECK`, 3 chỉ mục tổ hợp và kịch bản rollback `U2`. | [V2](src/main/resources/db/migration/V2__phase2_concurrency_and_constraints.sql), [Phase1BaselineValidator.java](src/main/java/org/example/platform/config/Phase1BaselineValidator.java), [U2](docs/phase2/migrations/U2__phase2_rollback_manual.sql) |
| Đăng ký chưa giới hạn IP, đọc body Auth chưa giới hạn luồng và sót ánh xạ lỗi DB. | Tách quota IP đăng ký 30 lượt/900s, đọc luồng tối đa 16.384 byte trả `413`, ánh xạ rõ mã SQL `1213`, `1205`, `3819`, `1406`, `1264` cùng `OptimisticLock` và gắn `X-Correlation-Id`. | [LoginRateLimiter.java](src/main/java/org/example/platform/security/LoginRateLimiter.java), [AuthJsonAdvice.java](src/main/java/org/example/controller/AuthJsonAdvice.java), [GlobalErrors.java](src/main/java/org/example/common/GlobalErrors.java), [CorrelationIdFilter.java](src/main/java/org/example/platform/observability/CorrelationIdFilter.java) |

## 6. Testing & Benchmark

Chiến lược kiểm thử kết hợp kiểm thử đơn vị, lát cắt `@WebMvcTest`, ArchUnit, kiểm thử tích hợp và đồng thời trên MySQL 8.4 qua Testcontainers cùng kiểm thử đầu cuối trên Docker Compose. Theo [PHASE2_TEST_REPORT.md](docs/phase2/PHASE2_TEST_REPORT.md), bản mã nguồn sau đợt hoàn thiện ghi nhận 123/123 Maven tests đạt trên 14 lớp kiểm thử, gồm 13 ca đồng thời `C01` đến `C13` trong [ConcurrencyCorrectnessTests.java](src/test/java/org/example/concurrency/ConcurrencyCorrectnessTests.java), 5 quy tắc ArchUnit và 211/211 kiểm tra đầu cuối qua `scripts/test-endpoints.py`.

Ngày 09/12/2026, hai pha chạy tuần tự trên cùng máy Kaggle (4 vCPU Intel Xeon 2.20 GHz, 31.35 GiB RAM, MySQL 8.0.46, OpenJDK 21.0.13.1, k6 v0.56.0). Cả hai dùng HikariCP tối đa 50 kết nối khi đo tải. [Manifest](kaggle/results/phase2-final-kaggle/kaggle_environment_manifest.json) ghi SHA-256 của từng JAR.

| Kịch bản | Phase 1 | Phase 2 | Nhận xét |
|---|---|---|---|
| B4 · Giỏ hàng | 479.64 RPS, P95 102.84 ms, 1 request lỗi | 188.47 RPS, P95 623.75 ms, 0 lỗi | Tối đa 100 VU dùng chung 3 tài khoản. P95 vượt ngưỡng 300 ms. |
| B5 · Danh sách đơn | 7 SELECT/request, 487.34 RPS, P95 118.22 ms | 3 SELECT/request, 515.56 RPS, P95 101.16 ms | RPS tăng 5.8%, P95 giảm 14.4%. |
| B6 · Đặt đơn đồng thời | 186 đơn, 22 phản hồi 5xx, tồn cuối cộng đã bán là 286/275 | 156 đơn, 0 phản hồi 5xx, đối soát đúng 275/275 | Tổng thời gian chờ khóa dòng tăng từ 7,961 lên 103,378 ms. |
| B7 · Tải hỗn hợp | 382.03 RPS, P95 486.48 ms | 369.60 RPS, P95 715.81 ms | P99 giảm từ 2,607.03 xuống 2,312.39 ms, đạt ngưỡng 2,500 ms. |

Phase 2 đạt ngưỡng k6 ở B2, B3, B5 và B7. B0, B1 và B4 vượt ngưỡng độ trễ. B6 không đặt ngưỡng k6. Trong B6, Phase 2 trả 1,841 phản hồi 409 và 15 phản hồi 400 khi đặt đơn. Script chỉ đếm theo HTTP status.

![Đối soát B5 và B6 trên Kaggle](kaggle/results/phase2-final-kaggle/kaggle_b5_b6_correctness.png)

Trong biểu đồ gốc, hai nhãn `400 EMPTY_CART` và `5xx Deadlock` biểu thị số phản hồi HTTP 400 và 5xx. Cần log chi tiết để xác định nguyên nhân.

Xem đầy đủ 8 kịch bản `B0` đến `B7` cùng biểu đồ còn lại tại [báo cáo Kaggle](kaggle/results/phase2-final-kaggle/README.md) và [PHASE1_VS_PHASE2_COMPARISON.md](docs/phase2/PHASE1_VS_PHASE2_COMPARISON.md).

## 7. Getting Started

Yêu cầu môi trường: Docker cùng Docker Compose v2, Python 3.10 trở lên để sinh khóa RSA cục bộ, và JDK 21 nếu chạy bộ test Maven trực tiếp trên máy.

Chuẩn bị cặp khóa RSA trong `.local/` và tệp `.env` từ `.env.example`, có thể đổi `SERVER_PORT` mặc định `8080` và `DB_PORT` mặc định `3306` nếu cổng bận:

```bash
# Linux / macOS (Bash)
python3 -m venv .venv
.venv/bin/pip install cryptography==50.0.2
.venv/bin/python scripts/generate-keys.py
.venv/bin/python scripts/prepare-docker-keys.py
cp -n .env.example .env
```

```powershell
# Windows (PowerShell)
python -m venv .venv
.\.venv\Scripts\pip install cryptography==50.0.2
.\.venv\Scripts\python scripts/generate-keys.py
.\.venv\Scripts\python scripts/prepare-docker-keys.py
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
```

Khởi chạy, nạp dữ liệu mẫu một lần trên cơ sở dữ liệu trống và dừng hệ thống an toàn mà không xóa volume:

```bash
docker compose up --build -d
docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u"$MYSQL_USER" "$MYSQL_DATABASE" < /opt/byteme/seed.sql'
docker compose down
```

Truy cập khi backend đã sẵn sàng:

- Kiểm tra sức khỏe: `http://localhost:8080/actuator/health`
- Swagger UI: `http://localhost:8080/swagger-ui/index.html`
- Đặc tả OpenAPI 3.0.3: `http://localhost:8080/openapi.yaml`

Để thử API bảo vệ trên Swagger UI, đăng nhập bằng `POST /api/auth/token` với tài khoản mẫu trong [seed.sql](src/main/resources/db/seed.sql) như `an.customer@byteme.example`, `huong.employee@byteme.example` hoặc `admin@byteme.example`, lấy `accessToken` rồi nhấn Authorize.

Chạy kiểm thử tự động:

```bash
# Toàn bộ 123 Maven tests (cần Docker cho Testcontainers; PowerShell đặt $env:MAVEN_BASEDIR = "." và dùng .\mvnw.cmd)
./mvnw -B test

# Kiểm thử đầu cuối 211 checks khi Docker Compose đang chạy trên dữ liệu seed
python -X utf8 scripts/test-endpoints.py
```

## 8. Limitations & Documentation

- Đã triển khai: 18 endpoint cho một nhà hàng, kiểm soát đồng thời trên MySQL 8.4, hợp đồng `ETag` cùng `If-Match` cho thực đơn, Flyway `V1` đến `V2` kèm rollback `U2`, truy vấn hai giai đoạn và ánh xạ lỗi kèm `X-Correlation-Id`.
- Chưa triển khai: `Idempotency-Key` cho `POST /api/orders` đang hoãn theo [ADR-004](docs/phase2/adr/ADR-004-deferred-scope-and-runtime-policy.md), đa chi nhánh, cổng thanh toán trực tuyến, phí giao hàng, thuế, mã giảm giá, refresh token hoặc thu hồi JWT.
- Hạn chế kỹ thuật hiện tại: khóa neo `users` gây giảm thông lượng dưới tải hotspot `B4`; `LoginRateLimiter` lưu trên RAM một tiến trình và bỏ qua `X-Forwarded-For`; trang HTML của Swagger UI chưa có `Content-Security-Policy` theo [security-report.md](docs/security-report.md) quét ở commit `e163fbbf`.
- Hướng phát triển tương lai: bổ sung bảng `idempotency_records` cho checkout, tối ưu cộng dồn giỏ hàng bằng `INSERT ... ON DUPLICATE KEY UPDATE`, chuyển rate limiter sang kho dùng chung khi chạy nhiều bản sao và tắt hoặc bảo vệ Swagger UI trên môi trường công khai.

Tài liệu chuyên sâu trong repository:

- Kiến trúc và cơ sở dữ liệu nền tảng Phase 1: [architecture-single-restaurant.md](docs/architecture-single-restaurant.md), [database-design.md](docs/database-design.md), [Project KTPM.md](docs/Project%20KTPM.md).
- Hợp đồng API: [openapi.yaml](src/main/resources/static/openapi.yaml).
- Tài liệu kỹ thuật Phase 2 và các ADR: [docs/phase2/README.md](docs/phase2/README.md), [ADR-001](docs/phase2/adr/ADR-001-concurrency-and-transaction-protocol.md), [ADR-002](docs/phase2/adr/ADR-002-admin-food-inventory-contract.md), [ADR-003](docs/phase2/adr/ADR-003-flyway-migration-and-read-optimization.md), [ADR-004](docs/phase2/adr/ADR-004-deferred-scope-and-runtime-policy.md).
- Kiểm thử, bảo mật và benchmark: [PHASE2_TEST_REPORT.md](docs/phase2/PHASE2_TEST_REPORT.md), [security-report.md](docs/security-report.md), [PHASE1_VS_PHASE2_COMPARISON.md](docs/phase2/PHASE1_VS_PHASE2_COMPARISON.md), [báo cáo Kaggle](kaggle/results/phase2-final-kaggle/README.md).
