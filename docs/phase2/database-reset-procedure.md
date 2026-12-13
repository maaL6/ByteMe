# Quy trình tái lập và khôi phục cơ sở dữ liệu (Database Reset Procedure)

- **Dự án:** ByteMe: Restaurant Ordering System Backend
- **Mục tiêu:** Thiết lập quy chuẩn reset dữ liệu xác định (deterministic) trước mỗi phiên benchmark và kịch bản kiểm thử, giải quyết triệt để vấn đề seed gốc không idempotent mà không làm ảnh hưởng đến dữ liệu ngoài phạm vi kiểm thử.

---

## 1. Phân định môi trường cơ sở dữ liệu & chính sách bảo vệ (Database Protection Policy)

Hệ thống phân tách rạch ròi các nhóm cơ sở dữ liệu với chính sách bảo vệ nghiêm ngặt:

1. **CSDL Kiểm thử Cô lập (Strictly Isolated Disposable Test DBs):**
   - Danh sách: `byteme_test`, `byteme_database_design`, `order_integration`, `auth_integration`.
   - Cơ chế cách ly: Thuộc test harness hoặc Testcontainers động. Được phép thực thi destructive reset tự động khi có cờ xác nhận `--confirm-destructive`.
2. **CSDL Dùng chung / Phát triển (Protected Shared / Local Dev / Benchmark DBs):**
   - Danh sách: `starter` (cấu hình trong `compose.yaml` với persistent volume), `byteme` (môi trường máy chủ Kaggle Benchmark).
   - **Chính sách an toàn tuyệt đối:** Script tự động **TỪ CHỐI TUYỆT ĐỐI** mọi thao tác destructive reset trên nhóm này (không có cờ ghi đè). Điều này ngăn chặn triệt để việc vô tình xóa dữ liệu phát triển của kỹ sư. Việc khởi tạo hoặc khôi phục CSDL dùng chung phải thực hiện bằng quy trình quản trị riêng biệt ngoài test harness.
3. **CSDL Ngoài Whitelist (Unknown / Production DBs):**
   - Mọi tên CSDL không nằm trong danh sách trắng đều bị từ chối ngay lập tức với mã lỗi 1.

---

## 2. Kiểm toán Ràng buộc Toàn vẹn & Thứ tự Phụ thuộc (Schema Invariants)

Bảng phân tích 7 bảng dữ liệu và thứ tự khóa ngoại (FK Dependency Graph):

```mermaid
graph TD
    users["users (id PK)"]
    categories["categories (id PK)"]
    foods["foods (id PK)"] -->|category_id RESTRICT| categories
    carts["carts (id PK)"] -->|user_id RESTRICT| users
    cart_items["cart_items (id PK)"] -->|cart_id CASCADE| carts
    cart_items -->|food_id RESTRICT| foods
    orders["orders (id PK)"] -->|user_id RESTRICT| users
    orders -.->|confirmed_by RESTRICT| users
    order_items["order_items (id PK)"] -->|order_id RESTRICT| orders
    order_items -->|food_id RESTRICT| foods
```

### Quy tắc xóa an toàn (Safe Deletion Order):
Do hầu hết các khóa ngoại đều sử dụng `ON DELETE RESTRICT` (ngăn chặn xóa bản ghi cha nếu còn bản ghi con tham chiếu), bất kỳ thao tác xóa nào cũng **bắt buộc phải tuân theo thứ tự đảo ngược (Reverse Topological Order)**:
1. `order_items` (Tham chiếu `orders` và `foods`)
2. `orders` (Tham chiếu `users`)
3. `cart_items` (Tham chiếu `carts` và `foods`)
4. `carts` (Tham chiếu `users`)
5. `foods` (Tham chiếu `categories`)
6. `categories` (Không có FK)
7. `users` (Không có FK)

---

## 3. Bản chất Phi đẳng trị (Non-Idempotent) của Seed Data gốc

- Tệp `seed.sql` sử dụng các câu lệnh `INSERT INTO` tường minh với Primary Key cố định (Users 1 đến 8, Foods 1 đến 18, Orders 1001 đến 1008...).
- Tệp **không sử dụng** `INSERT IGNORE` hoặc `ON DUPLICATE KEY UPDATE`.
- **Hệ quả:** Nếu chạy lại `seed.sql` trên cơ sở dữ liệu đã có dữ liệu mà chưa dọn dẹp, MySQL sẽ báo lỗi vi phạm khóa chính hoặc khóa unique (`uq_users_email`, `uq_foods_name`, `uq_carts_user`).
- **Giải pháp chuẩn hóa:** Bắt buộc phải thực hiện xóa sạch dữ liệu 7 bảng theo đúng thứ tự Reverse-FK trước khi nạp lại `seed.sql`.

---

## 4. Ngữ nghĩa rollback & kiểm toán rủi ro Partial Commit trong MySQL 8.4

> [!WARNING]
> **RỦI RO PARTIAL COMMIT VÀ STATEMENT-LEVEL ROLLBACK:**  
> Trong MySQL 8.4 InnoDB, không phải mọi lỗi SQL đều tự động rollback toàn bộ transaction!  
> Theo đặc tả của MySQL ([Error Handling in InnoDB](https://dev.mysql.com/doc/refman/8.4/en/innodb-error-handling.html)):
> - Các lỗi thông thường như vi phạm khóa chính (`1062`), vi phạm khóa ngoại (`1452`), dữ liệu quá dài (`1265`), hoặc lỗi cú pháp **CHỈ ROLLBACK DUY NHẤT CÂU LỆNH GẶP LỖI (Statement-level rollback)**, chứ KHÔNG rollback toàn bộ transaction!
> - Nếu client tiếp tục thực thi các câu lệnh tiếp theo trong tệp script và cuối cùng gửi lệnh `COMMIT`, MySQL sẽ commit toàn bộ các câu lệnh đã chạy thành công trước đó. Đây là **Partial Commit Hazard**, dẫn đến việc CSDL bị mất dữ liệu hoặc rơi vào trạng thái lai tạp không thể kiểm soát!

### Giải pháp Phòng vệ Đa tầng (Defense-in-Depth Rollback Guarantee)

1. **Client Execution: Tận dụng cơ chế mặc định của MySQL Batch Mode (Không dùng `--force`):**
   - Theo tài liệu chính thức MySQL ([Batch Mode](https://dev.mysql.com/doc/refman/8.4/en/batch-mode.html)), khi chạy ở chế độ batch (`--batch` hoặc đọc qua stdin), MySQL client **mặc định dừng thực thi ngay lập tức khi gặp lỗi đầu tiên và thoát với mã lỗi khác 0**.
   - Cờ `--abort-on-error` là **không hợp lệ** và không tồn tại trong MySQL 8.4 CLI (khiến client báo lỗi cú pháp tùy chọn). Thay vào đó, hành vi dừng khi có lỗi được kích hoạt tự nhiên bằng cách **TUYỆT ĐỐI KHÔNG TRUYỀN CỜ `--force` (`-f`)**.
   - Khi gặp lỗi, client dừng ngay và không gửi lệnh `COMMIT;`. Quá trình kết thúc làm ngắt kết nối socket/TCP, kích hoạt cơ chế tự động **ROLLBACK TOÀN BỘ TRANSACTION CHƯA COMMIT** của InnoDB.
2. **Không lồng ghép Transaction gián tiếp:**
   - Trong `scripts/reset-db.sql`, toàn bộ dữ liệu seed được nhúng trực tiếp, loại bỏ hoàn toàn lệnh `START TRANSACTION` phụ có trong `seed.sql` gốc (vì trong MySQL, lệnh `START TRANSACTION` khi đang có transaction mở sẽ gây Implicit Commit).
3. **Kiểm chứng thực nghiệm qua Failure Injection:**
   - Script `reset-database.py` cung cấp chế độ `--test-failure-injection` để kiểm chứng thực nghiệm rằng nếu tiêm lỗi cố ý trước `COMMIT`, toàn bộ transaction được rollback và dữ liệu ban đầu không bị biến đổi.

---

## 5. Phân định: Logical Reset vs. Physical / Database-State Reset

Cần phân biệt rạch ròi hai cấp độ khôi phục trạng thái CSDL trong kiểm thử và benchmark:

### A. Logical Deterministic Reset (Phạm vi của `scripts/reset-db.sql`)
- **Khái niệm:** Khôi phục toàn bộ các bản ghi nghiệp vụ, quan hệ khóa ngoại, dữ liệu seed D0 và các bất biến số lượng / tài chính.
- **Giới hạn AUTO_INCREMENT:**  
  Trong MySQL 8.4 InnoDB, bộ đếm AUTO_INCREMENT là một **high-water mark đơn điệu tăng**.
  Khi nạp seed với explicit ID (Users 1 đến 8, Foods 1 đến 18, Orders 1001 đến 1008), InnoDB tự động cập nhật bộ đếm lên $\max(\text{explicit\_id}) + 1$ **NẾU VÀ CHỈ NẾU** bộ đếm hiện tại nhỏ hơn ID nạp vào.
  Tuy nhiên, nếu trước đó một bài test đã tạo order có ID lớn hơn (ví dụ: `1009`, `2000`), việc `DELETE` toàn bộ bảng và `INSERT` lại 1001..1008 **KHÔNG BAO GIỜ KÉO LÙI BỘ ĐẾM AUTO_INCREMENT VỀ 1009**! Bộ đếm sẽ giữ nguyên ở mức `2001`. Đơn hàng tiếp theo không có ID tường minh sẽ nhận ID `2001`.
- **Đánh giá phù hợp:** Phù hợp cho các bài kiểm thử logic nghiệp vụ, service tests, web tests, nơi mà tính liên tục của ID không phải là điều kiện tiên quyết.

### B. Physical / Complete Database-State Reset (Vòng đời Disposable Database)
- **Khái niệm:** Khôi phục trạng thái CSDL vật lý tuyệt đối, bao gồm bộ đếm AUTO_INCREMENT trở về đúng giá trị khởi đầu, xóa sạch phân mảnh bảng (table space fragmentation), và đặt lại số hiệu transaction nội bộ.
- **Cơ chế triển khai:**
  - Vì các lệnh DDL (`ALTER TABLE ... AUTO_INCREMENT` hoặc `TRUNCATE`) không thể nằm trong transaction DML mà không gây Implicit Commit, cách duy nhất để đạt được Physical Reset là thông qua **Vòng đời CSDL Dùng một lần (Disposable Database Lifecycle)**:
    ```sql
    DROP DATABASE IF EXISTS `byteme_test`;
    CREATE DATABASE `byteme_test` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_ci;
    USE `byteme_test`;
    SOURCE src/main/resources/db/schema.sql;
    SOURCE src/main/resources/db/seed.sql;
    ```
  - Hoặc để Testcontainers khởi tạo một container MySQL mới hoàn toàn cho mỗi suite kiểm thử (đây chính là cơ chế mà Testcontainers áp dụng).
- **Đánh giá phù hợp:** Bắt buộc đối với các bài đo tải benchmark Kaggle CPU đo lường hiệu năng I/O hoặc các bài test yêu cầu ID phát sinh tiếp theo phải là `1009`.

---

## 6. Hướng dẫn Thực thi Công cụ (Usage Guide)

### 6.1. Kiểm tra an toàn trước khi chạy (Dry-run Mode - Mặc định)
```powershell
python scripts/reset-database.py --db byteme_test
```
Lệnh này kiểm tra kết nối, in hiện trạng dữ liệu và hiển thị kế hoạch hành động mà **hoàn toàn không thay đổi dữ liệu**.

### 6.2. Thực thi Logical Reset trên CSDL Test cô lập
```powershell
python scripts/reset-database.py --mode compose --db byteme_test --confirm-destructive
```

### 6.3. Kiểm thử Tiêm lỗi (Failure Injection Test)
Kiểm chứng thực nghiệm cơ chế Rollback:
```powershell
python scripts/reset-database.py --mode compose --db byteme_test --test-failure-injection
```

---

## 7. Ranh giới An toàn Tuyệt đối (Safety Boundary Checklist)
- [x] Tuyệt đối không xóa bất kỳ volume nào bằng `docker volume rm` hay `docker volume prune`.
- [x] Không bao giờ chạy `docker system prune` gây mất dữ liệu của các dự án khác trên máy.
- [x] Không thực hiện `DROP DATABASE` khi chưa xác minh môi trường test cô lập.
- [x] Không hardcode mật khẩu hay credentials nhạy cảm trong các file cấu hình công khai.
- [x] Mọi thay đổi dữ liệu phải dựa trên batch mode mặc định dừng khi gặp lỗi, bảo đảm ROLLBACK hoàn toàn khi gặp lỗi.
