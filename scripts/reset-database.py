#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
ByteMe Phase 2 — Logical Deterministic Database Reset & Verification Utility

Mục đích:
    Khôi phục trạng thái CSDL ban đầu (Baseline Seed D0) một cách an toàn và có kiểm chứng
    cho các môi trường kiểm thử cô lập (Disposable Test Databases).

Kiến trúc An toàn (Evidence-Based Safety Architecture):
    1. Phạm vi Reset: LOGICAL DETERMINISTIC RESET ONLY.
       Script khôi phục 100% dữ liệu nghiệp vụ, quan hệ khóa ngoại và bất biến số lượng / tổng tiền.
       Script KHÔNG bảo đảm Physical Reset (bộ đếm AUTO_INCREMENT là high-water mark đơn điệu tăng
       trong InnoDB; nếu từng phát sinh ID lớn hơn seed, AUTO_INCREMENT không tự giảm lùi).
       Nếu cần Physical Reset tuyệt đối, phải sử dụng vòng đời CSDL dùng một lần (Disposable DB Lifecycle:
       DROP/CREATE DATABASE) ngoài phạm vi DML.
    2. Dry-run mặc định: Mọi lần chạy không có cờ --confirm-destructive sẽ CHỈ kiểm tra
       kết nối, hiển thị kế hoạch hành động và thống kê hiện tại mà KHÔNG sửa đổi dữ liệu.
    3. Bảo vệ Tuyệt đối CSDL Dùng chung (Protected Shared Databases):
       - CSDL test cô lập (DISPOSABLE TEST DBS): byteme_test, byteme_database_design,
         order_integration, auth_integration.
       - CSDL dùng chung / phát triển (PROTECTED SHARED DBS): starter, byteme.
       - Script TỪ CHỐI TUYỆT ĐỐI mọi thao tác destructive reset trên starter/byteme (không có cờ override).
         Reset CSDL dùng chung phải được thực hiện bằng quy trình quản trị riêng biệt ngoài test harness.
    4. Client Execution Flags (Chống Partial Commit):
       - Dựa trên hành vi mặc định của MySQL batch client: khi chạy ở chế độ batch (--batch),
         MySQL client tự động dừng ngay lập tức khi gặp lỗi và trả exit code khác 0 (trừ phi có cờ --force).
       - TUYỆT ĐỐI KHÔNG sử dụng cờ --force (-f) hoặc cờ không hợp lệ như --abort-on-error.
       - Khi subprocess trả exit code khác 0, script dừng ngay và KHÔNG BAO GIỜ chạy xác minh như thể thành công.
       - Mật khẩu và thông tin xác thực được che giấu, không in ra logs.
    5. Kiểm thử Tiêm lỗi (Failure Injection Mode):
       Cung cấp cờ --test-failure-injection để kiểm chứng thực nghiệm cơ chế rollback của transaction.
"""

import argparse
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SQL_FILE = ROOT / "scripts" / "reset-db.sql"

# Danh mục CSDL kiểm thử cô lập hoàn toàn (được phép reset khi có --confirm-destructive)
DISPOSABLE_TEST_DATABASES = {
    "byteme_test",
    "byteme_database_design",
    "order_integration",
    "auth_integration",
}

# Danh mục CSDL phát triển / dùng chung (BỊ CẤM HOÀN TOÀN TRONG TEST HARNESS)
PROTECTED_SHARED_DATABASES = {
    "starter",
    "byteme",
}

ALL_ALLOWED_DATABASES = DISPOSABLE_TEST_DATABASES | PROTECTED_SHARED_DATABASES

EXPECTED_COUNTS = {
    "users": 8,
    "categories": 6,
    "foods": 18,
    "carts": 5,
    "cart_items": 6,
    "orders": 8,
    "order_items": 16,
}

EXPECTED_ORDER_TOTALS = {
    1001: 180000.00,
    1002: 77000.00,
    1003: 126000.00,
    1004: 130000.00,
    1005: 152000.00,
    1006: 90000.00,
    1007: 110000.00,
    1008: 125000.00,
}


def sanitize_message(msg: str, secret: str = "") -> str:
    """Che giấu mật khẩu trong thông điệp lỗi hoặc log."""
    if not msg:
        return ""
    sanitized = msg
    if secret and secret != "local-development-only":
        sanitized = sanitized.replace(secret, "******")
    return sanitized


def build_compose_command(db_name: str) -> list[str]:
    """Tạo danh sách đối số dòng lệnh cho Docker Compose."""
    # Lưu ý: Không dùng --force (-f) và không dùng cờ không hợp lệ như --abort-on-error.
    # Trong MySQL batch mode (--batch), mysql client mặc định dừng ngay khi gặp lỗi.
    return [
        "docker", "compose", "exec", "-T", "mysql", "sh", "-c",
        f'MYSQL_PWD="$MYSQL_PASSWORD" mysql --user="$MYSQL_USER" '
        f'--database="{db_name}" --batch --skip-column-names --default-character-set=utf8mb4'
    ]


def build_direct_command(db_name: str, host: str, port: str, user: str, password: str) -> list[str]:
    """Tạo danh sách đối số dòng lệnh cho MySQL CLI trực tiếp."""
    # Lưu ý: Không dùng --force (-f). MySQL client mặc định thoát khi có lỗi trong batch mode.
    return [
        "mysql",
        f"-h{host}",
        f"-P{port}",
        f"-u{user}",
        f"-p{password}",
        db_name,
        "--batch",
        "--skip-column-names",
        "--default-character-set=utf8mb4",
    ]


def run_sql_compose(db_name: str, sql_content: str) -> str:
    """Thực thi câu lệnh SQL qua Docker Compose container."""
    cmd = build_compose_command(db_name)
    proc = subprocess.run(
        cmd,
        input=sql_content,
        capture_output=True,
        text=True,
        encoding="utf-8",
        cwd=ROOT,
        timeout=60,
    )
    if proc.returncode != 0:
        error_msg = proc.stderr.strip() or proc.stdout.strip()
        raise RuntimeError(f"Lỗi MySQL Compose (Exit code {proc.returncode}): {error_msg}")
    return proc.stdout.strip()


def run_sql_direct(db_name: str, sql_content: str, host="127.0.0.1", port="3306", user="starter", password="local-development-only") -> str:
    """Thực thi câu lệnh SQL qua mysql CLI trực tiếp."""
    cmd = build_direct_command(db_name, host, port, user, password)
    proc = subprocess.run(
        cmd,
        input=sql_content,
        capture_output=True,
        text=True,
        encoding="utf-8",
        cwd=ROOT,
        timeout=60,
    )
    if proc.returncode != 0:
        raw_error = proc.stderr.strip() or proc.stdout.strip()
        clean_error = sanitize_message(raw_error, password)
        raise RuntimeError(f"Lỗi MySQL Direct (Exit code {proc.returncode}): {clean_error}")
    return proc.stdout.strip()


def check_connection(executor, db_name: str) -> tuple[bool, str]:
    """Kiểm tra khả năng kết nối tới CSDL."""
    try:
        executor(db_name, "SELECT 1;")
        return True, ""
    except Exception as e:
        return False, str(e)


def inspect_current_counts(executor, db_name: str):
    """Truy vấn hiện trạng số lượng bản ghi trước khi can thiệp (chỉ khi kết nối thành công)."""
    print("[*] Hiện trạng số lượng bản ghi trước can thiệp:")
    for table in EXPECTED_COUNTS.keys():
        try:
            output = executor(db_name, f"SELECT COUNT(*) FROM `{table}`;")
            count = output.split()[0] if output else "0"
            print(f"    - `{table}`: {count} dòng")
        except Exception as e:
            print(f"    - `{table}`: lỗi truy vấn ({e})")


def verify_database(executor, db_name: str) -> bool:
    """Xác minh các bất biến số lượng bản ghi và tổng tiền đơn hàng sau khi reset."""
    print("[+] Đang kiểm tra số lượng bản ghi các bảng (Table Row Counts)...")
    all_ok = True
    for table, expected in EXPECTED_COUNTS.items():
        query = f"SELECT COUNT(*) FROM `{table}`;"
        try:
            output = executor(db_name, query)
            actual = int(output.split()[0])
            status = "OK" if actual == expected else "FAIL"
            if status != "OK":
                all_ok = False
            print(f"    - Bảng `{table:12}`: Thực tế = {actual:2} | Kỳ vọng = {expected:2} -> [{status}]")
        except Exception as e:
            print(f"    - Bảng `{table:12}`: Lỗi truy vấn -> [{e}]")
            all_ok = False

    print("[+] Đang kiểm tra tổng tiền Order Item Snapshot (Financial Invariants)...")
    for order_id, expected_amount in EXPECTED_ORDER_TOTALS.items():
        query = f"SELECT COALESCE(SUM(unit_price * quantity), 0) FROM `order_items` WHERE order_id = {order_id};"
        try:
            output = executor(db_name, query)
            actual_amount = float(output.split()[0])
            status = "OK" if abs(actual_amount - expected_amount) < 0.01 else "FAIL"
            if status != "OK":
                all_ok = False
            print(f"    - Đơn hàng #{order_id}: Thực tế = {actual_amount:10.2f} VND | Kỳ vọng = {expected_amount:10.2f} VND -> [{status}]")
        except Exception as e:
            print(f"    - Đơn hàng #{order_id}: Lỗi truy vấn -> [{e}]")
            all_ok = False

    return all_ok


def test_failure_injection(executor, db_name: str) -> bool:
    """Kiểm chứng thực nghiệm tính năng Rollback khi tiêm lỗi có chủ đích trước COMMIT."""
    print("=" * 70)
    print(f"[*] BYTEME PHASE 2: BẮT ĐẦU KIỂM THỬ TIÊM LỖI (FAILURE INJECTION TEST)")
    print(f"    Mục tiêu: Chứng minh transaction rollback toàn bộ khi gặp lỗi trước COMMIT.")
    print("=" * 70)

    # 1. Ghi nhận số dòng ban đầu
    initial_counts = {}
    for table in EXPECTED_COUNTS.keys():
        out = executor(db_name, f"SELECT COUNT(*) FROM `{table}`;")
        initial_counts[table] = int(out.split()[0])

    print(f"[+] Hiện trạng trước tiêm lỗi: users={initial_counts.get('users')}, orders={initial_counts.get('orders')}")

    # 2. Xây dựng chuỗi lệnh có lỗi vi phạm ràng buộc có chủ đích trước COMMIT
    faulty_sql = """
SET NAMES utf8mb4 COLLATE utf8mb4_0900_as_ci;
START TRANSACTION;
DELETE FROM `order_items`;
DELETE FROM `orders`;
-- Tiêm lỗi có chủ đích: Insert trùng khóa chính đã tồn tại
INSERT INTO `users` (`id`, `full_name`, `email`, `phone`, `password_hash`, `role`, `status`, `created_at`, `updated_at`)
VALUES (1, 'Trùng lặp gây lỗi', 'duplicate@example.com', '0900000000', 'hash', 'CUSTOMER', 'ACTIVE', NOW(), NOW());
COMMIT;
"""
    print("[*] Thực thi câu lệnh SQL tiêm lỗi vi phạm ràng buộc khóa chính trước COMMIT...")
    error_caught = False
    try:
        executor(db_name, faulty_sql)
    except Exception as e:
        error_caught = True
        print(f"[+] Đã bắt được lỗi như kỳ vọng: {e}")

    if not error_caught:
        print("[!] THẤT BẠI: Câu lệnh tiêm lỗi không ném ra ngoại lệ!", file=sys.stderr)
        return False

    # 3. Kiểm tra xem dữ liệu có bị rollback nguyên vẹn không
    print("[*] Kiểm tra trạng thái cơ sở dữ liệu sau khi lỗi xảy ra...")
    post_counts = {}
    rollback_intact = True
    for table in EXPECTED_COUNTS.keys():
        out = executor(db_name, f"SELECT COUNT(*) FROM `{table}`;")
        post_counts[table] = int(out.split()[0])
        if post_counts[table] != initial_counts[table]:
            rollback_intact = False
            print(f"[!] Sai lệch bảng `{table}`: Trước = {initial_counts[table]}, Sau = {post_counts[table]} (KHÔNG ROLLBACK!)")

    if rollback_intact:
        print("[+] KIỂM THỬ THÀNH CÔNG: Transaction đã ROLLBACK hoàn toàn! Dữ liệu được bảo toàn 100%.")
        return True
    else:
        print("[!] KIỂM THỬ THẤT BẠI: Phát hiện Partial Commit hoặc mất dữ liệu sau lỗi!", file=sys.stderr)
        return False


def main(argv=None):
    if argv is None:
        argv = sys.argv[1:]

    parser = argparse.ArgumentParser(
        description="ByteMe Phase 2 — Logical Deterministic Database Reset & Verification Utility",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog="""
Ví dụ sử dụng:
  # Chế độ kiểm tra an toàn (Dry-run mặc định, không sửa dữ liệu):
  python scripts/reset-database.py --db byteme_test

  # Thực thi reset thực sự trên CSDL test cô lập:
  python scripts/reset-database.py --db byteme_test --confirm-destructive

  # Kiểm thử cơ chế Rollback bằng Failure Injection:
  python scripts/reset-database.py --db byteme_test --test-failure-injection
        """
    )
    parser.add_argument("--mode", choices=["compose", "direct"], default="compose", help="Phương thức kết nối (compose hoặc direct)")
    parser.add_argument("--db", default="byteme_test", help="Tên CSDL mục tiêu (mặc định: byteme_test)")
    parser.add_argument("--host", default="127.0.0.1", help="MySQL Host (chế độ direct)")
    parser.add_argument("--port", default="3306", help="MySQL Port (chế độ direct)")
    parser.add_argument("--user", default=os.environ.get("DB_USERNAME", "starter"), help="MySQL User")
    parser.add_argument("--password", default=os.environ.get("DB_PASSWORD", "local-development-only"), help="MySQL Password")
    parser.add_argument("--dry-run", action="store_true", default=False, help="Chỉ kiểm tra và in kế hoạch hành động mà không thay đổi dữ liệu")
    parser.add_argument("--confirm-destructive", action="store_true", default=False, help="Xác nhận thực hiện xóa và nạp lại dữ liệu (BẮT BUỘC để thực thi thật)")
    parser.add_argument("--test-failure-injection", action="store_true", default=False, help="Chạy kịch bản tiêm lỗi để kiểm chứng thực nghiệm cơ chế Rollback")

    args = parser.parse_args(argv)

    # 1. Ràng buộc an toàn tuyệt đối: Khóa bảo vệ CSDL Dùng chung / Phát triển
    if args.db in PROTECTED_SHARED_DATABASES:
        print("=" * 70, file=sys.stderr)
        print(f"[!] LỖI AN TOÀN TUYỆT ĐỐI: Cơ sở dữ liệu '{args.db}' là CSDL DÙNG CHUNG / PHÁT TRIỂN (PROTECTED).", file=sys.stderr)
        print(f"    Chính sách an toàn Phase 2 nghiêm cấm công cụ test harness tự động xóa CSDL dùng chung.", file=sys.stderr)
        print(f"    Reset bằng công cụ này CHỈ được phép trên các CSDL test cô lập: {sorted(list(DISPOSABLE_TEST_DATABASES))}.", file=sys.stderr)
        print(f"    Mọi yêu cầu xóa '{args.db}' đều bị từ chối triệt để.", file=sys.stderr)
        print("=" * 70, file=sys.stderr)
        return 1

    # 2. Ràng buộc an toàn: Kiểm tra Whitelist CSDL test cô lập
    if args.db not in DISPOSABLE_TEST_DATABASES:
        print("=" * 70, file=sys.stderr)
        print(f"[!] LỖI AN TOÀN NGHIÊM TRỌNG: Database '{args.db}' KHÔNG thuộc whitelist CSDL test được phép reset!", file=sys.stderr)
        print(f"    CSDL Test cô lập cho phép: {sorted(list(DISPOSABLE_TEST_DATABASES))}", file=sys.stderr)
        print("=" * 70, file=sys.stderr)
        return 1

    if not SQL_FILE.exists():
        print(f"[!] Không tìm thấy file script reset: {SQL_FILE}", file=sys.stderr)
        return 1

    def executor(target_db: str, query: str) -> str:
        if args.mode == "compose":
            return run_sql_compose(target_db, query)
        else:
            return run_sql_direct(target_db, query, host=args.host, port=args.port, user=args.user, password=args.password)

    # 3. Chạy kịch bản Tiêm lỗi nếu được yêu cầu
    if args.test_failure_injection:
        success = test_failure_injection(executor, args.db)
        return 0 if success else 1

    # 4. Xử lý chế độ DRY-RUN (Mặc định nếu thiếu --confirm-destructive)
    is_dry_run = args.dry_run or (not args.confirm_destructive)

    if is_dry_run:
        print("=" * 70)
        print(f"[*] BYTEME PHASE 2: CHẾ ĐỘ KIỂM TRA AN TOÀN [DRY-RUN]")
        print(f"    - Target Database: `{args.db}` (DISPOSABLE TEST)")
        print(f"    - Connection Mode: {args.mode}")
        print(f"    - Scope:           LOGICAL DETERMINISTIC RESET ONLY")
        print(f"    - Script File:     {SQL_FILE.name} (Pure DML Transaction, no DDL)")
        print(f"    - Error Handling:  MySQL Default Batch Mode (Auto-exit on error without --force)")
        print("=" * 70)
        print("[i] Thông tin an toàn: KHÔNG có thay đổi dữ liệu nào được thực hiện trong chế độ này.")
        
        # Thử kiểm tra kết nối và hiện trạng nếu server khả dụng
        connected, conn_err = check_connection(executor, args.db)
        if connected:
            print("[+] Kiểm tra kết nối tới cơ sở dữ liệu: THÀNH CÔNG")
            inspect_current_counts(executor, args.db)
        else:
            print(f"[!] Kiểm tra kết nối tới cơ sở dữ liệu: KHÔNG KHẢ DỤNG")
            print(f"    Chi tiết: {conn_err}")
            print("    (Nếu Docker Engine chưa bật hoặc MySQL chưa chạy, điều này là bình thường).")

        print("\n[*] Kế hoạch hành động khi thực thi (--confirm-destructive):")
        print("    1. Bắt đầu DML Transaction (START TRANSACTION).")
        print("    2. Xóa sạch 7 bảng theo thứ tự Reverse-FK (FOREIGN_KEY_CHECKS=1 bảo toàn).")
        print("    3. Nạp 100% Seed D0 chuẩn từ seed.sql.")
        print("    4. Xác nhận giao dịch (COMMIT) - MySQL batch mode tự động thoát và rollback nếu gặp lỗi.")
        print("    5. Xác minh 7 bất biến số lượng bản ghi và 8 bất biến tổng tiền đơn hàng.")
        print("\n[!] Chú ý kỹ thuật: Script này chỉ thực hiện Logical Reset. Để Physical Reset (reset AUTO_INCREMENT),")
        print("    hãy sử dụng vòng đời CSDL dùng một lần (DROP/CREATE DATABASE) ngoài transaction.")
        print("\n[!] Để thực thi reset thực sự, hãy chạy lại lệnh với cờ: --confirm-destructive")
        print("=" * 70)
        return 0

    # 5. Chế độ THỰC THI THẬT (khi có --confirm-destructive)
    print("=" * 70)
    print(f"[*] BYTEME PHASE 2: BẮT ĐẦU LOGICAL RESET DATABASE: `{args.db}` (Mode: {args.mode})")
    print(f"[*] CỜ PHÁ HỦY ĐÃ XÁC NHẬN: --confirm-destructive")
    print("=" * 70)

    sql_content = SQL_FILE.read_text(encoding="utf-8")

    try:
        print("[*] Thực thi xóa dữ liệu Reverse-FK và nạp Seed D0 trong Pure DML...")
        executor(args.db, sql_content)
        print("[+] Thực thi DML reset thành công!")
    except Exception as e:
        print(f"[!] Thực thi SQL thất bại: {e}", file=sys.stderr)
        print(f"[i] Toàn bộ transaction đã bị hủy bỏ bởi MySQL và không có Partial Commit.", file=sys.stderr)
        return 1

    # 6. Xác minh tính toàn vẹn dữ liệu
    success = verify_database(executor, args.db)

    print("=" * 70)
    if success:
        print("[+] XÁC MINH HOÀN TẤT: CƠ SỞ DỮ LIỆU ĐÃ ĐƯỢC RESET VỀ BASELINE LOGICAL CHUẨN XÁC 100%!")
        return 0
    else:
        print("[!] XÁC MINH THẤT BẠI: Phát hiện sai lệch số lượng hoặc bất biến dữ liệu!", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
