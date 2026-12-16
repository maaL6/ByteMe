"""Run ByteMe variants sequentially on a single Linux CPU runtime."""

import argparse
from collections import defaultdict
from contextlib import contextmanager
import csv
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import secrets
import socket
from statistics import median
import subprocess
import tempfile
from threading import Event, Thread
import time
from urllib.error import URLError
from urllib.request import Request, urlopen


HERE = Path(__file__).resolve().parent
SEED = HERE.parents[1] / "scripts" / "phase2-seed.sql"
WORKLOADS = ("read", "login", "checkout", "mixed")
CHECKOUT_VUS = 32
DEMO_PASSWORD = "ByteMeDemo!2026"


def command(args):
    return subprocess.check_output(args, stderr=subprocess.STDOUT, text=True).strip()


def mysql(sql, db=None):
    args = ["mysql", "--user=root", "--batch", "--skip-column-names"]
    if db:
        args.append(db)
    subprocess.run(args, input=sql, check=True)


def sql_query(db, sql):
    return command(["mysql", "--user=root", "--batch", "--skip-column-names", db, "-e", sql])


@contextmanager
def database(bundle, workload):
    db = "bytemebench" + secrets.token_hex(6)
    password = secrets.token_hex(24)
    mysql(f"CREATE DATABASE {db} CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_ci;".encode())
    try:
        mysql(
            f"CREATE USER '{db}'@'localhost' IDENTIFIED BY '{password}';"
            f"GRANT SELECT, INSERT, UPDATE, DELETE ON {db}.* TO '{db}'@'localhost';".encode()
        )
        mysql((bundle / "schema.sql").read_bytes(), db)
        mysql(SEED.read_bytes(), db)
        for migration in sorted(bundle.glob("migration-*.sql")):
            mysql(migration.read_bytes(), db)
        if workload == "checkout":
            mysql(
                f"INSERT INTO cart_items (cart_id, food_id, quantity) "
                f"SELECT id, 1, 1 FROM carts WHERE id <= {CHECKOUT_VUS};".encode(), db
            )
        yield db, password
    finally:
        mysql(f"DROP DATABASE {db}; DROP USER IF EXISTS '{db}'@'localhost';".encode())


def get(url, token=None):
    headers = {"Authorization": f"Bearer {token}"} if token else {}
    with urlopen(Request(url, headers=headers), timeout=3) as response:
        return response.read()


def login(base, user):
    body = json.dumps({
        "email": f"bench{user}@byteme.example", "password": DEMO_PASSWORD
    }).encode()
    request = Request(base + "/api/auth/token", body, {"Content-Type": "application/json"})
    with urlopen(request, timeout=15) as response:
        return json.load(response)["accessToken"]


def verify_read_payloads(base, token):
    menu = json.loads(get(base + "/api/foods?categoryId=1"))
    search = json.loads(get(base + "/api/foods/search?q=Noodle"))
    page = json.loads(get(base + "/api/orders?status=PENDING&orderType=DINE_IN&page=0&size=20", token))
    actual = (len(menu), len(search), len(page["content"]), page["totalElements"])
    if actual != (236, 89, 20, 16000):
        raise RuntimeError(f"Unexpected menu, search or order payload sizes: {actual}")


@contextmanager
def server(bundle, db, password, temp, output):
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    base = f"http://127.0.0.1:{port}"
    mysql_port = int(os.environ.get("MYSQL_TCP_PORT", "3306"))
    env = {
        **os.environ,
        "SPRING_PROFILES_ACTIVE": "benchmark",
        "SERVER_PORT": str(port),
        "DB_URL": f"jdbc:mysql://127.0.0.1:{mysql_port}/{db}?sslMode=DISABLED&allowPublicKeyRetrieval=true",
        "DB_USERNAME": db,
        "DB_PASSWORD": password,
        "AUTH_JWT_PRIVATE_KEY_FILE": str(temp / "private.pem"),
        "AUTH_JWT_PUBLIC_KEY_FILE": str(temp / "public.pem"),
        "AUTH_LOGIN_IP_LIMIT": "1000000",
        "AUTH_LOGIN_EMAIL_LIMIT": "1000000",
        "AUTH_LOGIN_WINDOW_SECONDS": "900",
        "AUTH_ACCESS_TOKEN_TTL_SECONDS": "5400",
    }
    java = ["java", "-Xms512m", "-Xmx2g", "-jar", str(bundle / "application.jar")]
    with (output / "server.log").open("wb") as log:
        process = subprocess.Popen(java, stdout=log, stderr=subprocess.STDOUT, env=env)
        try:
            deadline = time.monotonic() + 300
            while process.poll() is None and time.monotonic() < deadline:
                try:
                    if json.loads(get(base + "/actuator/health"))["status"] == "UP":
                        break
                except (URLError, TimeoutError):
                    pass
                time.sleep(1)
            else:
                raise RuntimeError(f"ByteMe startup failed. See {output / 'server.log'}")
            yield base
        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=30)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()


def run_k6(base, workload, duration, sessions, output, warmup=False):
    args = [
        "k6", "run", "--quiet", "--no-color",
        "-e", f"BASE_URL={base}", "-e", f"WORKLOAD={workload}",
        "-e", f"DURATION_SECONDS={duration}", "-e", f"SESSIONS_FILE={sessions}",
        "-e", f"CHECKOUT_VUS={CHECKOUT_VUS}",
    ]
    if not warmup:
        args += ["--out", f"json={output / 'k6.json.gz'}"]
    with (output / ("warmup.log" if warmup else "k6.log")).open("wb") as log:
        subprocess.run(args + [str(HERE / "phase2.js")], stdout=log, stderr=subprocess.STDOUT, check=True)


@contextmanager
def scrape_metrics(base, token, output):
    endpoint = base + "/actuator/prometheus"
    finished = Event()
    errors = []

    def save_snapshot():
        sample = get(endpoint, token)
        (output / f"prometheus-{time.time_ns()}.txt").write_bytes(sample)

    def sample_during_load():
        while not finished.wait(2):
            try:
                save_snapshot()
            except (URLError, TimeoutError) as error:
                errors.append(str(error))

    save_snapshot()
    worker = Thread(target=sample_during_load)
    worker.start()
    try:
        yield
    finally:
        finished.set()
        worker.join()
        try:
            save_snapshot()
        finally:
            (output / "scrape-errors.json").write_text(json.dumps(errors), encoding="utf-8")


def stock_at_start(db, workload):
    food_id = 1 if workload == "checkout" else 2
    return int(sql_query(db, f"SELECT stock_quantity FROM foods WHERE id = {food_id}"))


def stock_audit(db, workload, initial):
    food_id = 1 if workload == "checkout" else 2
    orders, units, non_unit_orders = map(int, sql_query(db, f"""
        SELECT COUNT(*), COALESCE(SUM(oi.quantity), 0), COALESCE(SUM(oi.quantity <> 1), 0)
        FROM order_items oi JOIN orders o ON o.id = oi.order_id
        WHERE oi.food_id = {food_id} AND o.id > 80000 AND o.status <> 'CANCELLED'
    """).split())
    final = stock_at_start(db, workload)
    return {
        "initial_stock": initial, "final_stock": final, "committed_orders": orders,
        "committed_units": units, "oversold_units": max(0, units - initial),
        "oversold_orders": None if non_unit_orders else max(0, orders - initial),
        "orders_with_quantity_other_than_one": non_unit_orders,
        "stock_discrepancy": final + units - initial,
    }


def percentile(values, fraction):
    position = (len(values) - 1) * fraction
    lower = int(position)
    upper = min(lower + 1, len(values) - 1)
    return values[lower] + (position - lower) * (values[upper] - values[lower])


def summarize(raw, workload, duration):
    import gzip

    groups = defaultdict(list)
    elapsed_ms = 0
    dropped = 0
    with gzip.open(raw, "rt", encoding="utf-8") as stream:
        for line in stream:
            sample = json.loads(line)
            if sample["type"] != "Point":
                continue
            metric, data = sample["metric"], sample["data"]
            if metric == "benchmark_latency_ms":
                groups[data["tags"]["operation"]].append(
                    (data["value"], data["tags"]["outcome"], data["tags"]["status_code"])
                )
            elif metric == "benchmark_elapsed_ms":
                elapsed_ms = max(elapsed_ms, data["value"])
            elif metric == "dropped_iterations":
                dropped += int(data["value"])

    all_samples = [sample for samples in groups.values() for sample in samples]
    window_s = max(0.001 if workload == "checkout" else duration, elapsed_ms / 1000)
    if not all_samples or (workload == "checkout" and len(all_samples) != CHECKOUT_VUS):
        raise RuntimeError(f"Incomplete {workload} run. See {raw.parent / 'k6.log'}")

    def aggregate(samples):
        durations = sorted(value for value, _, _ in samples)
        errors = sum(outcome == "error" for _, outcome, _ in samples)
        return {
            "requests": len(samples), "rps": round(len(samples) / window_s, 3),
            "p95_ms": round(percentile(durations, 0.95), 3),
            "p99_ms": round(percentile(durations, 0.99), 3), "errors": errors,
            "error_pct": round(100 * errors / len(samples), 4),
            "http_429": sum(status == "429" for _, _, status in samples),
            "stock_conflicts": sum(outcome == "stock_conflict" for _, outcome, _ in samples),
            "ok": sum(outcome == "ok" for _, outcome, _ in samples),
        }

    return {
        **aggregate(all_samples), "window_seconds": window_s, "dropped_iterations": dropped,
        "by_operation": {operation: aggregate(samples) for operation, samples in sorted(groups.items())},
    }


def measure(bundle, workload, duration, output, temp):
    output.mkdir(parents=True)
    print(f"{output.parent.parent.name} {workload} {output.name}", flush=True)
    customer_count = {"checkout": CHECKOUT_VUS, "mixed": 64}.get(workload, 0)
    with database(bundle, workload) as (db, password):
        with server(bundle, db, password, temp, output) as base:
            employee = login(base, 257)
            verify_read_payloads(base, employee)
            sessions = temp / "sessions.json"
            sessions.write_text(json.dumps({
                "employee": employee, "password": DEMO_PASSWORD,
                "customers": [login(base, user) for user in range(1, customer_count + 1)],
            }), encoding="utf-8")
            run_k6(base, "read", 10, sessions, output, warmup=True)
            initial = stock_at_start(db, workload) if customer_count else None
            with scrape_metrics(base, employee, output):
                run_k6(base, workload, duration, sessions, output)
        # Wait for app shutdown before auditing committed transactions.
        stock = stock_audit(db, workload, initial) if customer_count else None
    summary = summarize(output / "k6.json.gz", workload, duration)
    return {**summary, "stock": stock}


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def write_tables(rows, output):
    fields = ["variant", "commit", "workload", "trial", "operation", "requests", "window_seconds",
              "rps", "p95_ms", "p99_ms", "errors", "error_pct", "http_429", "stock_conflicts",
              "dropped_iterations", "oversold_orders", "oversold_units", "stock_discrepancy"]
    with (output / "trials.csv").open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fields, extrasaction="ignore")
        writer.writeheader()
        for row in rows:
            writer.writerow({**row, **(row["stock"] or {}), "operation": "all"})
            for operation, stats in row["by_operation"].items():
                writer.writerow({**row, **stats, "operation": operation})

    groups = defaultdict(list)
    for row in rows:
        groups[(row["variant"], row["commit"], row["workload"])].append(row)
    with (output / "comparison.csv").open("w", encoding="utf-8", newline="") as stream:
        metrics = ["rps", "p95_ms", "p99_ms", "error_pct"]
        writer = csv.writer(stream)
        writer.writerow(["workload", "variant", "commit", "trials",
                         *[f"{metric}_median" for metric in metrics],
                         "oversold_orders_sum", "oversold_orders_max", "dropped_iterations_sum",
                         "stock_discrepancy_abs_max"])
        for (variant, commit, workload), trials in sorted(groups.items(), key=lambda group: (group[0][2], group[0][0])):
            audits = [r["stock"] for r in trials if r["stock"] is not None]
            oversold = [audit["oversold_orders"] for audit in audits]
            comparable = bool(oversold) and None not in oversold
            writer.writerow([workload, variant, commit, len(trials),
                             *[round(median(r[metric] for r in trials), 4) for metric in metrics],
                             sum(oversold) if comparable else "", max(oversold) if comparable else "",
                             sum(r["dropped_iterations"] for r in trials),
                             max((abs(audit["stock_discrepancy"]) for audit in audits), default="")])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--variant", nargs=2, action="append", required=True, metavar=("LABEL", "BUNDLE"))
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--repeats", type=int, default=3)
    parser.add_argument("--duration", type=int, default=60, help="seconds for each arrival-rate workload")
    parser.add_argument("--workload", action="append", choices=WORKLOADS)
    args = parser.parse_args()
    if args.repeats < 1 or args.duration < 1:
        parser.error("--repeats and --duration must be positive")
    variants = {}
    for label, folder in args.variant:
        if not re.fullmatch(r"[A-Za-z0-9_-]+", label) or label in variants:
            parser.error("Variant labels must be unique and use letters, digits, underscores or hyphens")
        bundle = Path(folder).resolve()
        commit = (bundle / "commit.txt").read_text().strip()
        if not re.fullmatch(r"[0-9a-f]{40}", commit):
            parser.error(f"Expected a full Git commit SHA in {bundle / 'commit.txt'}")
        variants[label] = (bundle, commit)
    workloads = tuple(dict.fromkeys(args.workload or WORKLOADS))
    output = args.out.resolve()
    output.mkdir(parents=True)
    is_linux = platform.system() == "Linux"
    cgroups = [Path("/sys/fs/cgroup") / name for name in ("cpu.max", "memory.max")]
    metadata = {
        "platform": platform.platform(),
        "cpu": command(["lscpu"]) if is_linux else platform.processor(),
        "memory": command(["free", "-b"]) if is_linux else None,
        "cgroup_limits": {path.name: path.read_text().strip() for path in cgroups if path.is_file()},
        "cpu_affinity": sorted(os.sched_getaffinity(0)) if hasattr(os, "sched_getaffinity") else None,
        "java": command(["java", "-version"]),
        "mysql_server": command(["mysql", "-uroot", "-Nse", "SELECT VERSION()"]),
        "k6": command(["k6", "version"]), "duration_seconds": args.duration, "trials": args.repeats,
        "workloads": workloads, "checkout_vus": CHECKOUT_VUS,
        "benchmark_sha256": {p.name: sha256(p) for p in (SEED, HERE / "phase2.js", Path(__file__))},
        "variants": {
            label: {"commit": commit, "sha256": {p.name: sha256(p) for p in (
                bundle / "application.jar", bundle / "schema.sql", *sorted(bundle.glob("migration-*.sql"))
            )}}
            for label, (bundle, commit) in variants.items()
        },
    }
    (output / "environment.json").write_text(json.dumps(metadata, indent=2), encoding="utf-8")
    rows = []
    with tempfile.TemporaryDirectory() as directory:
        temp = Path(directory)
        subprocess.run(["openssl", "genpkey", "-algorithm", "RSA", "-pkeyopt",
                        "rsa_keygen_bits:2048", "-out", str(temp / "private.pem")],
                       stderr=subprocess.DEVNULL, check=True)
        subprocess.run(["openssl", "pkey", "-pubout", "-in", str(temp / "private.pem"),
                        "-out", str(temp / "public.pem")], check=True)
        for workload in workloads:
            for trial in range(1, args.repeats + 1):
                labels = list(variants)
                order = labels if trial % 2 else reversed(labels)
                for label in order:
                    bundle, commit = variants[label]
                    path = output / label / workload / f"trial-{trial}"
                    stats = measure(bundle, workload, args.duration, path, temp)
                    row = {"variant": label, "commit": commit, "workload": workload, "trial": trial, **stats}
                    (path / "summary.json").write_text(json.dumps(row, indent=2), encoding="utf-8")
                    rows.append(row)
                    write_tables(rows, output)


if __name__ == "__main__":
    main()
