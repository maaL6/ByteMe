"""Đo EXPLAIN / EXPLAIN ANALYZE trên hai container byteme-bench-before và byteme-bench-after.

In bảng Markdown: kiểu truy cập, index, số dòng ước tính và trung vị thời gian của 9 lần chạy.
Mỗi container chạy mysql:8.4 (mật khẩu root và database đều là bench) với schema.sql cũ hoặc mới,
rồi nạp seed.sql và dữ liệu từ scripts/generate-bulk-data.py.
"""
import argparse
from pathlib import Path
import re
import statistics
import subprocess
import sys

from queries import build_queries

RUNS = 9


def run(version, sql, args):
    command = ["docker", "exec", "-i", f"byteme-bench-{version}",
               "mysql", "-uroot", "-pbench", "bench", "-N", "-B"]
    if args.mysql_port is not None:
        command = ["mysql"]
        if args.mysql_config:
            command.append(f"--defaults-extra-file={args.mysql_config.resolve()}")
        else:
            command.append("--user=root")
        command.extend(["--protocol=TCP", "--host=127.0.0.1", f"--port={args.mysql_port}",
                        f"bench_{version}", "-N", "-B"])
    result = subprocess.run(
        command,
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


def measure(version, sql, args):
    raw_plan = run(version, "EXPLAIN FORMAT=TRADITIONAL " + sql, args)
    plan = raw_plan.splitlines()[0].split("\t")
    access, key, rows, extra = plan[4], plan[6], plan[9], plan[11]
    analyze_sql = "EXPLAIN ANALYZE " + sql
    run(version, analyze_sql, args)  # Warm up this plan outside the timed sample.
    analyses = [run(version, analyze_sql, args) for _ in range(RUNS)]
    milliseconds = statistics.median(map(root_time, analyses))
    summary = f"`{access}` / `{key}` / {rows}" + (" (filesort)" if "filesort" in extra else "")
    return summary, milliseconds, raw_plan, analyses


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mysql-port", type=int, help="Use local MySQL databases bench_before and bench_after")
    parser.add_argument("--mysql-config", type=Path, help="Local MySQL option file with [client] credentials")
    parser.add_argument("--plans", type=Path, help="Save SQL and raw EXPLAIN output to this file")
    args = parser.parse_args()
    if args.mysql_config and (args.mysql_port is None or not args.mysql_config.is_file()):
        parser.error("--mysql-config requires --mysql-port and an existing MySQL option file")
    sys.stdout.reconfigure(encoding="utf-8")
    for version in ("before", "after"):
        # MySQL cập nhật thống kê ở luồng nền, nên ngay sau khi nạp dữ liệu kế hoạch có thể chưa đúng.
        run(version, "ANALYZE TABLE foods, orders", args)
    print("| Truy vấn | Trước: type / key / rows ước tính | Sau: type / key / rows ước tính | Trước (ms) | Sau (ms) |")
    print("|---|---|---|---:|---:|")
    plans = []
    for (name, before_sql), (_, after_sql) in zip(build_queries("before"), build_queries("after"), strict=True):
        before_rows = run("before", before_sql, args)
        after_rows = run("after", after_sql, args)
        if before_rows != after_rows:
            raise SystemExit(f"Kết quả trước và sau khác nhau: {name}")
        before, before_ms, before_plan, before_runs = measure("before", before_sql, args)
        after, after_ms, after_plan, after_runs = measure("after", after_sql, args)
        print(f"| {name} | {before} | {after} | {before_ms:.2f} | {after_ms:.2f} |")
        if args.plans:
            for version, sql, plan, runs in (
                ("before", before_sql, before_plan, before_runs),
                ("after", after_sql, after_plan, after_runs),
            ):
                plans.append(f"{name} [{version}]\n{sql};\nEXPLAIN (tab-separated)\n{plan}")
                plans.extend(f"EXPLAIN ANALYZE #{index}\n{result}"
                             for index, result in enumerate(runs, 1))
    if args.plans:
        args.plans.write_text("\n".join(plans), encoding="utf-8")


if __name__ == "__main__":
    main()
