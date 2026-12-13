import json
import os
import subprocess
import urllib.request

BASE_URL = (os.environ.get("BYTEME_BASE_URL") or os.environ.get("BASE_URL") or "http://127.0.0.1:8080").rstrip("/")
DB_CONTAINER = os.environ.get("BYTEME_BENCH_MYSQL_CONTAINER", "byteme-bench-mysql")


def get_mysql_counts():
    cmd = [
        "docker", "exec", DB_CONTAINER, "sh", "-c",
        'MYSQL_PWD="root-only" mysql -uroot -sse "SHOW GLOBAL STATUS WHERE Variable_name IN (\'Questions\', \'Com_select\');"',
    ]
    res = subprocess.run(cmd, capture_output=True, text=True, check=True)
    stats = {}
    for line in res.stdout.splitlines():
        parts = line.split()
        if len(parts) == 2:
            stats[parts[0]] = int(parts[1])
    return stats


login_req = urllib.request.Request(
    f"{BASE_URL}/api/auth/token",
    data=json.dumps({"email": "huong.employee@byteme.example", "password": "ByteMeDemo!2026"}).encode(),
    headers={"Content-Type": "application/json"},
)
with urllib.request.urlopen(login_req, timeout=10) as res:
    token = json.loads(res.read())["accessToken"]

# Warm up Hibernate query plan cache before counting SQL statements.
urllib.request.urlopen(
    urllib.request.Request(f"{BASE_URL}/api/orders?page=0&size=20", headers={"Authorization": f"Bearer {token}"}),
    timeout=10,
).read()

before = get_mysql_counts()
for _ in range(10):
    with urllib.request.urlopen(
        urllib.request.Request(f"{BASE_URL}/api/orders?page=0&size=20", headers={"Authorization": f"Bearer {token}"}),
        timeout=10,
    ) as res_orders:
        orders_data = json.loads(res_orders.read())
after = get_mysql_counts()
cal = get_mysql_counts()

cli_q = cal.get("Questions", 0) - after.get("Questions", 0)
cli_s = cal.get("Com_select", 0) - after.get("Com_select", 0)
net_q = (after.get("Questions", 0) - before.get("Questions", 0) - cli_q) / 10.0
net_s = (after.get("Com_select", 0) - before.get("Com_select", 0) - cli_s) / 10.0

print(f"Base URL: {BASE_URL}")
print(f"Orders count returned: {len(orders_data['content'])}")
print(f"Total elements: {orders_data['totalElements']}")
print(f"Net Com_select/req (10-run avg): {net_s:.2f}")
print(f"Net Questions/req (10-run avg): {net_q:.2f}")
