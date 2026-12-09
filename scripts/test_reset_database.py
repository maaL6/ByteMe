#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Unit Tests for scripts/reset-database.py

Kiểm thử các cơ chế an toàn của công cụ reset database bằng mocking subprocess:
1. Dry-run mặc định không chạy SQL destructive.
2. Protected databases (starter, byteme) bị từ chối triệt để.
3. Database ngoài whitelist bị từ chối triệt để.
4. Lệnh tạo ra KHÔNG chứa cờ không hợp lệ --abort-on-error.
5. Lệnh tạo ra KHÔNG chứa cờ nguy hiểm --force hoặc -f.
6. Lỗi subprocess được truyền thành mã thoát thất bại (exit code != 0).
7. Không bao giờ báo thành công khi subprocess thất bại.
8. Mật khẩu / secrets được che giấu trong thông điệp lỗi, không bị in ra logs.
"""

import sys
import unittest
from pathlib import Path
from unittest.mock import MagicMock, patch

# Đảm bảo import được module reset-database
sys.path.insert(0, str(Path(__file__).resolve().parent))
import importlib

reset_db = importlib.import_module("reset-database")


class TestResetDatabaseSafety(unittest.TestCase):

    def test_command_construction_no_invalid_flags(self):
        """Kiểm tra command tạo ra không chứa --abort-on-error và không chứa --force."""
        compose_cmd = reset_db.build_compose_command("byteme_test")
        direct_cmd = reset_db.build_direct_command("byteme_test", "127.0.0.1", "3306", "starter", "secret123")

        for cmd in [compose_cmd, direct_cmd]:
            cmd_str = " ".join(cmd)
            self.assertNotIn("--abort-on-error", cmd_str, "Command không được chứa cờ không hợp lệ --abort-on-error")
            self.assertNotIn("--force", cmd_str, "Command không được chứa cờ nguy hiểm --force")
            self.assertNotIn("-f", cmd, "Command không được chứa cờ nguy hiểm -f")
            self.assertIn("--batch", cmd_str, "Command phải kích hoạt batch mode của MySQL")

    def test_protected_database_starter_rejected(self):
        """Kiểm tra database dùng chung 'starter' bị từ chối triệt để."""
        code = reset_db.main(["--db", "starter", "--confirm-destructive"])
        self.assertEqual(code, 1, "Database 'starter' phải bị từ chối với exit code 1")

    def test_protected_database_byteme_rejected(self):
        """Kiểm tra database dùng chung 'byteme' bị từ chối triệt để."""
        code = reset_db.main(["--db", "byteme", "--confirm-destructive"])
        self.assertEqual(code, 1, "Database 'byteme' phải bị từ chối với exit code 1")

    def test_non_whitelist_database_rejected(self):
        """Kiểm tra database lạ ngoài whitelist bị từ chối triệt để."""
        code = reset_db.main(["--db", "production_db", "--confirm-destructive"])
        self.assertEqual(code, 1, "Database ngoài whitelist phải bị từ chối với exit code 1")

    @patch("subprocess.run")
    def test_dry_run_does_not_execute_destructive_sql(self, mock_run):
        """Kiểm tra dry-run mặc định không thực thi câu lệnh SQL destructive."""
        # Giả lập kết nối thất bại hoặc thành công đơn giản
        mock_run.return_value = MagicMock(returncode=0, stdout="1", stderr="")
        
        # Chạy không có cờ --confirm-destructive
        code = reset_db.main(["--db", "byteme_test"])
        self.assertEqual(code, 0, "Dry run phải trả exit code 0")

        # Kiểm tra các câu lệnh gửi qua subprocess: chỉ có SELECT 1 hoặc SELECT COUNT, không có DELETE/INSERT
        for call_args in mock_run.call_args_list:
            input_sql = call_args.kwargs.get("input", "")
            self.assertNotIn("DELETE FROM", input_sql, "Dry run tuyệt đối không được gửi lệnh DELETE")
            self.assertNotIn("INSERT INTO", input_sql, "Dry run tuyệt đối không được gửi lệnh INSERT")

    @patch("subprocess.run")
    def test_subprocess_failure_propagates_and_aborts(self, mock_run):
        """Kiểm tra khi subprocess trả exit code khác 0, script phải trả lỗi và dừng ngay."""
        mock_run.return_value = MagicMock(returncode=1, stdout="", stderr="ERROR 1064 (42000): Syntax error")

        code = reset_db.main(["--db", "byteme_test", "--confirm-destructive"])
        self.assertEqual(code, 1, "Khi subprocess thất bại, main phải trả exit code 1")

    def test_secret_sanitization(self):
        """Kiểm tra mật khẩu được che giấu trong thông điệp lỗi."""
        raw_error = "Error connecting with password super_secret_pass_123 on host 127.0.0.1"
        sanitized = reset_db.sanitize_message(raw_error, "super_secret_pass_123")
        self.assertNotIn("super_secret_pass_123", sanitized, "Mật khẩu không được xuất hiện trong thông điệp")
        self.assertIn("******", sanitized, "Mật khẩu phải được thay thế bằng chuỗi ẩn")


if __name__ == "__main__":
    unittest.main()
