#!/usr/bin/env python3
"""
ByteMe Phase 2 — Benchmark Suite Orchestrator (B0 through B7)
Executes k6 load tests, captures summary statistics, and outputs structured reports.
"""

import os
import sys
import json
import time
import shutil
import subprocess
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
BENCHMARKS_DIR = REPO_ROOT / "kaggle" / "script" / "benchmarks"
TARGET_DIR = Path(os.environ.get("BYTEME_BENCH_OUT_DIR", str(REPO_ROOT / "target" / "benchmarks")))
RESET_SQL = REPO_ROOT / "scripts" / "reset-db.sql"
DB_CONTAINER = os.environ.get("BYTEME_BENCH_MYSQL_CONTAINER", "byteme-bench-mysql")


def find_k6_executable() -> str:
    env_bin = os.environ.get("K6_BIN")
    if env_bin:
        return env_bin
    local_win = REPO_ROOT.parent / "tools" / "k6.exe"
    if local_win.is_file():
        return str(local_win)
    path_bin = shutil.which("k6")
    if path_bin:
        return path_bin
    raise FileNotFoundError("Could not locate k6 binary. Set K6_BIN or add k6 to PATH.")


K6_EXE = find_k6_executable()

TARGET_DIR.mkdir(parents=True, exist_ok=True)

BENCHMARKS = [
    {
        "id": "B0",
        "name": "Historical Replication (Foods+Search+Cart+Auth Loop)",
        "script": "b0_historical.js",
        "reset_before": True,
    },
    {
        "id": "B1",
        "name": "Isolated Menu Read (GET /api/foods)",
        "script": "b1_menu_read.js",
        "reset_before": False,
    },
    {
        "id": "B2",
        "name": "Isolated Search Read (GET /api/foods/search)",
        "script": "b2_search_read.js",
        "reset_before": False,
    },
    {
        "id": "B3",
        "name": "Isolated Auth Token (POST /api/auth/token - BCrypt)",
        "script": "b3_auth.js",
        "reset_before": False,
    },
    {
        "id": "B4",
        "name": "Cart Operations (GET /api/cart & POST /api/cart/items)",
        "script": "b4_cart.js",
        "reset_before": True,
    },
    {
        "id": "B5",
        "name": "Order Listing N+1 Profile (GET /api/orders)",
        "script": "b5_order_list.js",
        "reset_before": False,
    },
    {
        "id": "B6",
        "name": "Checkout Contention & Deadlock (POST /api/orders)",
        "script": "b6_checkout.js",
        "reset_before": True,
    },
    {
        "id": "B7",
        "name": "Realistic Mixed Production Workload",
        "script": "b7_mixed.js",
        "reset_before": True,
    },
]

def reset_database():
    print("[*] Resetting database via scripts/reset-db.sql...")
    sql_text = RESET_SQL.read_text(encoding="utf-8")
    db_user = os.environ.get("DB_USERNAME", "starter")
    db_password = os.environ.get("DB_PASSWORD", "local-development-only")
    res = subprocess.run(
        [
            "docker", "exec", "-i",
            "-e", f"MYSQL_PWD={db_password}",
            DB_CONTAINER,
            "mysql", "--batch", f"-u{db_user}", "starter",
        ],
        input=sql_text,
        capture_output=True,
        text=True,
        encoding="utf-8",
    )
    if res.returncode != 0:
        print(f"[!] Warning: DB reset failed: {res.stderr}")
    else:
        print("    -> Database reset successfully.")

def run_single_benchmark(b_info):
    b_id = b_info["id"]
    script_path = BENCHMARKS_DIR / b_info["script"]
    json_out = TARGET_DIR / f"{b_id}_summary.json"
    txt_out = TARGET_DIR / f"{b_id}_output.txt"

    if b_info.get("reset_before"):
        reset_database()

    print(f"\n=======================================================")
    print(f"[*] Running {b_id}: {b_info['name']}")
    print(f"    Script: {script_path}")
    print(f"=======================================================")

    cmd = [
        str(K6_EXE),
        "run",
        "--summary-trend-stats=avg,min,med,max,p(90),p(95),p(99)",
        "--summary-export", str(json_out),
        str(script_path),
    ]

    t0 = time.time()
    proc = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    elapsed = time.time() - t0

    with open(txt_out, "w", encoding="utf-8") as f:
        f.write(proc.stdout)
        if proc.stderr:
            f.write("\n--- STDERR ---\n")
            f.write(proc.stderr)

    print(f"[*] Completed {b_id} in {elapsed:.1f}s (Exit code: {proc.returncode})")

    # Parse JSON summary if available
    summary = {}
    if json_out.exists():
        try:
            with open(json_out, "r", encoding="utf-8") as f:
                data = json.load(f)
            metrics = data.get("metrics", {})
            http_reqs = metrics.get("http_reqs", {})
            if "values" in http_reqs:
                http_reqs = http_reqs["values"]
            duration = metrics.get("http_req_duration", {})
            if "values" in duration:
                duration = duration["values"]
            failed = metrics.get("http_req_failed", {})
            if "values" in failed:
                failed = failed["values"]
            checks = metrics.get("checks", {})
            if "values" in checks:
                checks = checks["values"]

            p99_val = duration.get("p(99)")
            if p99_val is None:
                raise ValueError(f"{b_id}: missing p(99) in http_req_duration; refusing max fallback")

            threshold_failures = []
            for metric_name, metric_obj in metrics.items():
                thresholds = metric_obj.get("thresholds") if isinstance(metric_obj, dict) else None
                if isinstance(thresholds, dict):
                    for expr, val in thresholds.items():
                        breached = (not val.get("ok", True)) if isinstance(val, dict) else bool(val)
                        if breached:
                            threshold_failures.append(f"{metric_name}: {expr}")
            if not any(isinstance(m, dict) and isinstance(m.get("thresholds"), dict) and m.get("thresholds") for m in metrics.values()):
                threshold_status = "NO_PERF_THRESHOLD"
            elif threshold_failures:
                threshold_status = "FAIL"
            else:
                threshold_status = "PASS"

            summary = {
                "id": b_id,
                "name": b_info["name"],
                "k6_exit_code": proc.returncode,
                "threshold_status": threshold_status,
                "threshold_failures": threshold_failures,
                "total_reqs": http_reqs.get("count", 0),
                "rps": http_reqs.get("rate", 0.0),
                "avg_ms": duration.get("avg", 0.0),
                "p50_ms": duration.get("med", 0.0),
                "p90_ms": duration.get("p(90)", 0.0),
                "p95_ms": duration.get("p(95)", 0.0),
                "p99_ms": p99_val,
                "max_ms": duration.get("max", 0.0),
                "fail_rate": failed.get("value", failed.get("rate", 0.0)) * 100,
                "checks_passed": checks.get("passes", 0),
                "checks_failed": checks.get("fails", 0),
            }
            print(f"    RPS:      {summary['rps']:.2f}")
            print(f"    P50:      {summary['p50_ms']:.2f} ms")
            print(f"    P95:      {summary['p95_ms']:.2f} ms")
            print(f"    P99:      {summary['p99_ms']:.2f} ms")
            print(f"    Fail:     {summary['fail_rate']:.2f}%")
        except Exception as e:
            print(f"[!] Error parsing summary: {e}")

    return summary

def main():
    target_ids = sys.argv[1:] if len(sys.argv) > 1 else [b["id"] for b in BENCHMARKS]
    results = []

    for b in BENCHMARKS:
        if b["id"] in target_ids:
            res = run_single_benchmark(b)
            if res:
                results.append(res)

    results_file = TARGET_DIR / "all_results.json"
    with open(results_file, "w", encoding="utf-8") as f:
        json.dump(results, f, indent=2)

    print("\n" + "=" * 80)
    print("                      BENCHMARK RESULTS SUMMARY TABLE")
    print("=" * 80)
    print(f"{'ID':<4} | {'Benchmark Name':<32} | {'RPS':>9} | {'P50 (ms)':>9} | {'P95 (ms)':>9} | {'P99 (ms)':>9} | {'Fail %':>7}")
    print("-" * 80)
    for r in results:
        print(f"{r['id']:<4} | {r['name'][:32]:<32} | {r['rps']:>9.2f} | {r['p50_ms']:>9.2f} | {r['p95_ms']:>9.2f} | {r['p99_ms']:>9.2f} | {r['fail_rate']:>6.2f}%")
    print("=" * 80)

if __name__ == "__main__":
    main()
