"""Đo EXPLAIN / EXPLAIN ANALYZE trên hai container byteme-bench-before và byteme-bench-after.

In bảng Markdown: kiểu truy cập, index, số dòng ước tính và trung vị thời gian của 9 lần chạy.
Mỗi container chạy mysql:8.4 (mật khẩu root và database đều là bench) với schema.sql cũ hoặc mới,
rồi nạp seed.sql và dữ liệu từ scripts/generate-bulk-data.py.
"""
import re
import statistics
import subprocess
import sys

from queries import build_queries

RUNS = 9


def run(version, sql):
    result = subprocess.run(
        ["docker", "exec", "-i", f"byteme-bench-{version}", "mysql", "-uroot", "-pbench", "bench", "-N", "-B"],
        input=f"SET NAMES utf8mb4 COLLATE utf8mb4_0900_as_ci;\n{sql};\n",
        capture_output=True, text=True, encoding="utf-8")
    if result.returncode:
        raise SystemExit(f"Lỗi khi chạy trên byteme-bench-{version}:\n{result.stderr}\n{sql}")
    return result.stdout


def root_time(analyze):
    match = re.search(r"actual time=[\d.e+-]+\.\.([\d.e+-]+)", analyze)
    if not match:
        raise SystemExit(f"Không đọc được thời gian từ EXPLAIN ANALYZE:\n{analyze}")
    return float(match.group(1))


def measure(version, sql):
    run(version, sql)  # làm nóng buffer pool
    plan = run(version, "EXPLAIN FORMAT=TRADITIONAL " + sql).splitlines()[0].split("\t")
    access, key, rows, extra = plan[4], plan[6], plan[9], plan[11]
    milliseconds = statistics.median(root_time(run(version, "EXPLAIN ANALYZE " + sql)) for _ in range(RUNS))
    summary = f"`{access}` / `{key}` / {rows}" + (" (filesort)" if "filesort" in extra else "")
    return summary, milliseconds


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    for version in ("before", "after"):
        # MySQL cập nhật thống kê ở luồng nền, nên ngay sau khi nạp dữ liệu kế hoạch có thể chưa đúng.
        run(version, "ANALYZE TABLE foods, orders")
    print("| Truy vấn | Trước: type / key / rows ước tính | Sau: type / key / rows ước tính | Trước (ms) | Sau (ms) |")
    print("|---|---|---|---:|---:|")
    for (name, before_sql), (_, after_sql) in zip(build_queries("before"), build_queries("after"), strict=True):
        before, before_ms = measure("before", before_sql)
        after, after_ms = measure("after", after_sql)
        print(f"| {name} | {before} | {after} | {before_ms:.2f} | {after_ms:.2f} |")


if __name__ == "__main__":
    main()
