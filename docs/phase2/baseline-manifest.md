# ByteMe Phase 2: Baseline Manifest

**Mã tài liệu:** `MAN-P2-00-BASELINE`  
**Ngày lập:** 11/11/2026  
**Trạng thái thẩm định:** `AUDITED_AND_FROZEN`  
**Quyền sửa đổi:** Đóng băng sau khi hoàn thành Task P2-00.

---

## 1. Định danh Kho chứa & Mốc Nền tảng (Repository & Commit Metadata)

- **Repository URL:** `https://github.com/Nguyen-XuanTung/Phase-2-Restaurant-Ordering-System-Project.git`
- **Baseline Git SHA:** `510f6415b6af535ceec77213f0b0c7d5082123f7`
- **Commit Message:** `docs: viết lại README súc tích, loại bỏ văn phong AI slop`
- **Nhánh nền (Base Branch):** `master` (remote: `origin/master`)
- **Nhánh làm việc (Working Branch):** `TungBeng`
- **Local Tag đóng băng:** `p1-frozen-for-phase2` (trỏ trực tiếp vào SHA `510f6415...`)
- **Trạng thái Remote Tag:** Không push tag này lên GitHub remote.

---

## 2. Thông số Môi trường Kỹ thuật (Runtime & Tooling Versions)

| Thành phần | Phiên bản thực tế | Nguồn xác minh | Ghi chú vận hành |
|---|---|---|---|
| **Java JDK** | `Java 21.0.10 LTS` (Oracle Corp, build `21.0.10+8-LTS-217`) | `javac -version`, Maven build log | Đã xác minh qua Java 21 runtime. |
| **Maven** | `Apache Maven 3.9.11` | `.mvn/wrapper/` (dist 3.9.11-bin) | Sử dụng Maven Wrapper. |
| **Spring Boot** | `3.5.16` | `pom.xml` | Spring Framework 6.2.x, Jakarta EE 10. |
| **MySQL (DB)** | `MySQL 8.4 InnoDB` | `compose.yaml` (image: `mysql:8.4`) | Triển khai qua Docker Compose hoặc Testcontainers. |
| **Docker CLI** | `Docker version 29.7.2, build a7dcaa6` | `docker --version` | Desktop client context: `desktop-linux`. |
| **Docker Compose** | `Docker Compose version v5.5.1` | `docker compose version` | Sẵn sàng cho multi-container orchestration. |
| **Docker Engine** | `UNAVAILABLE (Daemon Stopped)` | `docker ps` trả về pipe connection error | Cần bật Docker Desktop trước khi chạy integration tests. |
| **Testcontainers** | `1.21.4` | `pom.xml` dependency | Yêu cầu Docker Engine hoạt động. |
| **ArchUnit** | `1.4.1` | `pom.xml` dependency | Chạy kiểm thử kiến trúc độc lập không cần Docker. |
| **k6** | `UNAVAILABLE (Host CLI)` | Kaggle runtime có k6 v0.48+ | Trên Kaggle benchmark k6 được nạp qua script. |

---

## 3. Checksum các Tệp Cấu hình & Dữ liệu Nền tảng (Cryptographic Hashes)

Tất cả các checksum được tính toán bằng thuật toán SHA-256 từ các file tại commit `510f6415...`:

| Tệp tin | Đường dẫn trong Repository | SHA-256 Checksum |
|---|---|---|
| **pom.xml** | `pom.xml` | `0D67A2956F7DC910EBA9FC649A48F0984506B101709DCC6C94005DAF9F62B367` |
| **compose.yaml** | `compose.yaml` | `F42E6E47F8870FA72EDB2879E1FC407AE1FB5F7BF676043B944977B812A4B637` |
| **application.yml** | `src/main/resources/application.yml` | `5619A0E3E85BE86A767A4F8257AC3F99407338C2AC757427B08B93AE5E69C2C1` |
| **schema.sql** | `src/main/resources/db/schema.sql` | `287A0B47C078386182FF1CCC691C7AB2D908E30FB0C578531D9E56F4EE7AA870` |
| **seed.sql** | `src/main/resources/db/seed.sql` | `D8BC88C402E841484200A287309D039C073B0EB4DB4FD170D7520FF148A2621E` |
| **openapi.yaml** | `src/main/resources/static/openapi.yaml` | `6A74C401E505FBBA3B90B82461D2B9695F313E440AEBEA7C0B0A824A0210E662` |
| **00-handoff.md (đã gỡ sau dọn dẹp)** | Tài liệu bàn giao ban đầu trước G0 (đã hợp nhất vào ADR và báo cáo triển khai) | `0228A40813DC35E7F40B4F37FF9F62FFB937326C21EE8FE00043861B121E27ED` |

---

## 4. Phân tích Khác biệt & Giới hạn của Benchmark Lịch sử (Historical Benchmark Assessment)

### 4.1. Tình trạng commit `ed8be73`
- Báo cáo benchmark lịch sử của nhóm Pha 1 (ngày 26/10/2026, lưu trong `kaggle/results/phase1-baseline/README.md`) ghi nhận JAR được build từ commit `ed8be73`.
- **Kết quả kiểm toán thực tế trong Git:** Commit `ed8be73` **HOÀN TOÀN KHÔNG TỒN TẠI (UNAVAILABLE)** trong cây lịch sử commit của repository hiện tại (`git cat-file -t ed8be73` trả về lỗi *Not a valid object name*).
- **Nguyên nhân:** Commit này xuất phát từ commit tree cũ trước khi repo được tái cấu trúc / rewrite history, hoặc từ môi trường local fork độc lập của nhóm Pha 1.

### 4.2. Giới hạn của kết quả lịch sử (99.48 RPS)
- Workload lịch sử (kịch bản B0 Legacy): chỉ có 4 requests/iteration (3 GET + 1 POST login) + `sleep(0.1s)`. **Hoàn toàn không có thao tác ghi hoặc đặt hàng (checkout) nào.**
- Không lưu kèm metrics tiêu thụ CPU, JFR JVM profiling, GC pauses, trạng thái kết nối HikariCP hay MySQL lock waits.
- **Quy tắc nghiệm thu:** Số liệu 99.48 RPS lịch sử **không được coi là baseline chính thức để so sánh cải tiến hiệu năng Pha 2**. Baseline chính thức của Pha 2 bắt buộc phải được đo đạc lại trên commit `510f6415...` với các bộ workload chuẩn hóa B0 đến B7 tại task `P2-03`.

---

## 5. Quy trình Lệnh Thực thi Chuẩn hóa (Standard Commands)

### 5.1. Lệnh Biên dịch & Đóng gói (Build & Package)
Trên Windows PowerShell (sử dụng biến môi trường `MAVEN_BASEDIR=.` để tránh xung đột đường dẫn chứa ký tự Unicode có dấu):
```powershell
cmd.exe /c "set ""MAVEN_BASEDIR=."" && set ""JAVA_HOME=C:\Program Files\Java\jdk-21.0.10"" && .\mvnw.cmd clean package -DskipTests"
```

### 5.2. Lệnh Kiểm thử Kiến trúc & Unit Tests (Không phụ thuộc Docker)
```powershell
cmd.exe /c "set ""MAVEN_BASEDIR=."" && set ""JAVA_HOME=C:\Program Files\Java\jdk-21.0.10"" && .\mvnw.cmd test -Dtest=ArchitectureTest,AdaptersTest,FoodServiceTest,OrderServiceTest,RateLimiterTest,AuthWebAndServiceTest,FoodCartSecurityTest,LoginIpFilterTest,OrderWebTest"
```

### 5.3. Lệnh kiểm thử toàn bộ tích hợp (yêu cầu Docker Engine hoạt động)
```powershell
cmd.exe /c "set ""MAVEN_BASEDIR=."" && set ""JAVA_HOME=C:\Program Files\Java\jdk-21.0.10"" && .\mvnw.cmd test"
```

---

## 6. Trạng thái Xác minh Thực tế (Verification Status at Freeze)

- **Mã nguồn (Compilation):** **VERIFIED_BY_BUILD**: 69 source files biên dịch thành công 100% với JDK 21.
- **Kiểm thử Kiến trúc (ArchitectureTest):** **VERIFIED_BY_TEST**: 5/5 ArchUnit rules PASS.
- **Kiểm thử Đơn vị & Web API (Unit & WebMvc):** **VERIFIED_BY_TEST**: 53/53 tests PASS (gồm FoodServiceTest, OrderServiceTest, RateLimiterTest, AdaptersTest, LoginIpFilterTest, AuthWebAndServiceTest, FoodCartSecurityTest, OrderWebTest).
- **Tổng số tests PASS không cần Docker:** **58/58 tests PASS (0 failures, 0 errors)**.
- **Kiểm thử Tích hợp CSDL thật (Integration Tests với Testcontainers):** **ENVIRONMENT_BLOCKED** (3 test classes: `OrderIntegrationTest`, `AuthIntegrationTest`, `DatabaseDesignTests` chưa thực thi được do Docker Desktop daemon chưa được bật trên máy Windows).
- **Mã nguồn nghiệp vụ:** Giữ nguyên trạng 100% không chỉnh sửa logic Pha 1.
