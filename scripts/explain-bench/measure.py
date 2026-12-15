"""Đo EXPLAIN / EXPLAIN ANALYZE trên hai container byteme-bench-before và byteme-bench-after.

In bảng Markdown: kiểu truy cập, index, số dòng ước tính và trung vị thời gian của 9 lần chạy.
Mỗi container chạy mysql:8.4 (mật khẩu root và database đều là bench) với schema.sql cũ hoặc mới,
rồi nạp seed.sql và dữ liệu từ scripts/generate-bulk-data.py.
"""
import os, re, subprocess, statistics, sys
sys.stdout.reconfigure(encoding="utf-8")
HERE = os.path.dirname(os.path.abspath(__file__))
def queries(v):
    out = subprocess.run([sys.executable, os.path.join(HERE, "queries.py"), v], capture_output=True, text=True, encoding="utf-8",
                         env={**os.environ, "PYTHONIOENCODING": "utf-8"}).stdout
    lines = out.splitlines()
    res = []
    for i, l in enumerate(lines):
        if l.startswith("SELECT '=== "):
            name = l[len("SELECT '=== "):l.index("' AS q")]
            res.append((name, lines[i + 1][:-1]))
    return res
def run(v, sql):
    r = subprocess.run(["docker", "exec", "-i", f"byteme-bench-{v}", "mysql", "-uroot", "-pbench", "bench", "-N", "-B"],
                       input="SET NAMES utf8mb4 COLLATE utf8mb4_0900_as_ci;\n" + sql, capture_output=True, text=True, encoding="utf-8")
    if r.returncode: raise SystemExit(r.stderr)
    return r.stdout
rows = {}
for v in ["before", "after"]:
    for name, sql in queries(v):
        run(v, sql + ";")
        plan = run(v, "EXPLAIN FORMAT=TRADITIONAL " + sql + ";").split("\n")[0].split("\t")
        typ, key, nrows, extra = plan[4], plan[6], plan[9], plan[11]
        times = []
        for _ in range(9):
            a = run(v, "EXPLAIN ANALYZE " + sql + ";")
            times.append(float(re.search(r"actual time=[\d.e+-]+\.\.([\d.e+-]+)", a).group(1)))
        rows.setdefault(name, {})[v] = (typ, key, nrows, extra, statistics.median(times))
print("| Truy vấn | Trước: type / key / rows ước tính | Sau: type / key / rows ước tính | Trước (ms) | Sau (ms) |")
print("|---|---|---|---:|---:|")
for name, r in rows.items():
    b, a = r["before"], r["after"]
    f = lambda x: f"`{x[0]}` / `{x[1]}` / {x[2]}" + (" (filesort)" if "filesort" in x[3] else "")
    print(f"| {name} | {f(b)} | {f(a)} | {b[4]:.2f} | {a[4]:.2f} |")
