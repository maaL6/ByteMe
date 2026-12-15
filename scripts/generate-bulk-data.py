"""Sinh dữ liệu lớn cho đo hiệu năng database.

Chạy SAU schema.sql và seed.sql, vì đơn tham chiếu danh mục 1-6 và nhân viên id 2 của seed.
Mặc định: 2.000 món, 20.000 khách, 200.000 đơn, 600.000 dòng order_items (khoảng 80 MB SQL).

    python scripts/generate-bulk-data.py -o .local/bulk-data.sql
    mysql -u starter -p starter < .local/bulk-data.sql

ID bắt đầu từ 100.001 để không đụng ID của seed. Dữ liệu cố định theo --seed nên hai lần sinh
cho cùng kết quả, số đo trước/sau so được với nhau.
"""
import argparse
import random
import sys
from datetime import datetime, timedelta

HASH = "$2b$10$G62Lilvg88zuj9uaBhyVS.6353AW89LP/D3PEnYridbRObApk.MfW"  # ByteMeDemo!2026, như seed
BASE_ID = 100_001
# Bắt đầu cùng lúc với danh mục và nhân viên của seed, để không có đơn nào cũ hơn dữ liệu nó tham chiếu.
START = datetime(2026, 9, 1)
END = START + timedelta(days=90)
EMPLOYEE_ID = 2
BATCH = 1000

DISHES = {
    1: ["Phở", "Bún", "Miến", "Hủ tiếu", "Bánh canh", "Bún riêu", "Bún bò", "Mì Quảng"],
    2: ["Cơm", "Cơm tấm", "Cơm chiên", "Cơm niêu", "Xôi", "Cơm gà"],
    3: ["Bánh mì", "Bánh mì que", "Bánh bao", "Bánh cuốn", "Bánh xèo"],
    4: ["Đậu hũ", "Nấm", "Rau củ", "Cơm chay", "Bún chay", "Lẩu chay"],
    5: ["Trà", "Cà phê", "Sinh tố", "Nước ép", "Sữa đậu nành", "Trà sữa"],
    6: ["Chè", "Bánh flan", "Kem", "Sữa chua", "Bánh bông lan", "Tàu hũ"],
}
TOPPINGS = ["bò", "gà", "heo quay", "sườn", "cá", "tôm", "mực", "trứng", "chả", "xá xíu", "nấm",
            "đậu hũ", "rau thơm", "đào", "vải", "dừa", "đậu xanh", "sen", "khoai môn", "chanh dây",
            "xoài", "dâu", "sữa", "mè đen", "lá dứa", "cay", "đặc biệt", "nhà làm", "ít đường", "thập cẩm"]
PHRASES = ["nước dùng ninh xương", "ăn kèm rau sống", "nướng than hoa", "chiên giòn", "đồ chua",
           "hành phi", "nước chấm chua ngọt", "đậu phộng rang", "mỡ hành", "nước cốt dừa", "đá xay",
           "phù hợp ăn chay", "món bán chạy", "công thức gia truyền", "nguyên liệu trong ngày"]
LAST = ["Nguyễn", "Trần", "Lê", "Phạm", "Hoàng", "Huỳnh", "Phan", "Vũ", "Võ", "Đặng", "Bùi", "Đỗ"]
MIDDLE = ["Văn", "Thị", "Minh", "Thanh", "Quốc", "Ngọc", "Hoàng", "Thu", "Anh", "Gia"]
FIRST = ["An", "Bình", "Chi", "Dũng", "Hà", "Hương", "Khoa", "Linh", "Nam", "Phúc", "Quân", "Trang", "Vy"]
# Phần lớn đơn đã xong; hàng chờ của nhân viên (PENDING..SHIPPING) khoảng 10%.
STATUSES = ["COMPLETED"] * 80 + ["CANCELLED"] * 10 + ["PENDING", "CONFIRMED", "PROCESSING", "SHIPPING"] * 2 + ["PENDING"] * 2


def q(value):
    if value is None:
        return "NULL"
    if isinstance(value, (int, float)):
        return str(value)
    if isinstance(value, datetime):
        return "'" + value.strftime("%Y-%m-%d %H:%M:%S") + "'"
    return "'" + str(value).replace("\\", "\\\\").replace("'", "''") + "'"


def random_time(rnd, start):
    return start + timedelta(seconds=rnd.randint(0, int((END - start).total_seconds())))


def insert(out, table, columns, rows):
    for start in range(0, len(rows), BATCH):
        chunk = rows[start:start + BATCH]
        out.write(f"INSERT INTO `{table}` (" + ", ".join(f"`{c}`" for c in columns) + ") VALUES\n")
        out.write(",\n".join("(" + ", ".join(q(v) for v in row) + ")" for row in chunk))
        out.write(";\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("-o", "--output", help="file SQL đầu ra (mặc định: stdout)")
    parser.add_argument("--foods", type=int, default=2_000)
    parser.add_argument("--users", type=int, default=20_000)
    parser.add_argument("--orders", type=int, default=200_000)
    parser.add_argument("--items-per-order", type=int, default=3)
    parser.add_argument("--seed", type=int, default=2026)
    args = parser.parse_args()
    rnd = random.Random(args.seed)
    sys.stdout.reconfigure(encoding="utf-8")
    out = open(args.output, "w", encoding="utf-8", newline="\n") if args.output else sys.stdout

    out.write("-- Sinh bởi scripts/generate-bulk-data.py; nạp sau schema.sql và seed.sql.\n")
    out.write("SET NAMES utf8mb4 COLLATE utf8mb4_0900_as_ci;\nSET time_zone = '+00:00';\n")
    out.write("SET unique_checks = 0;\nSET foreign_key_checks = 0;\nSTART TRANSACTION;\n")

    foods = []
    for i in range(args.foods):
        food_id = BASE_ID + i
        category = rnd.randint(1, 6)
        name = f"{rnd.choice(DISHES[category])} {' '.join(rnd.sample(TOPPINGS, 2))} #{food_id}"
        description = ", ".join(rnd.sample(PHRASES, 3)).capitalize() + "."
        price = rnd.randrange(15, 150) * 1000
        status = "ACTIVE" if rnd.random() < 0.9 else "INACTIVE"
        foods.append((food_id, category, name, description, f"{price}.00", None, rnd.randint(0, 500), status,
                      START, START))
    insert(out, "foods", ["id", "category_id", "name", "description", "price", "image_url", "stock_quantity",
                          "status", "created_at", "updated_at"], foods)

    users, joined = [], {}
    for i in range(args.users):
        user_id = BASE_ID + i
        created = joined[user_id] = random_time(rnd, START)
        users.append((user_id, f"{rnd.choice(LAST)} {rnd.choice(MIDDLE)} {rnd.choice(FIRST)}",
                      f"bulk{user_id}@byteme.example", f"09{user_id:08d}", HASH, "CUSTOMER", "ACTIVE",
                      created, created))
    insert(out, "users", ["id", "full_name", "email", "phone", "password_hash", "role", "status",
                          "created_at", "updated_at"], users)

    food_ids = [f[0] for f in foods]
    prices = {f[0]: f[4] for f in foods}
    names = {f[0]: f[2] for f in foods}
    order_columns = ["id", "user_id", "status", "order_type", "table_number", "recipient_name", "shipping_phone",
                     "shipping_address", "payment_method", "note", "confirmed_by", "confirmed_at", "cancelled_at",
                     "completed_at", "created_at", "updated_at"]
    item_columns = ["order_id", "food_id", "food_name", "unit_price", "quantity", "created_at"]
    orders, items = [], []
    for i in range(args.orders):
        order_id = BASE_ID + i
        user_id = BASE_ID + rnd.randrange(args.users)
        status = rnd.choice(STATUSES)
        created = random_time(rnd, joined[user_id])  # đơn chỉ có sau khi khách tạo tài khoản
        dine_in = rnd.random() < 0.5
        updated = created + timedelta(minutes=rnd.randint(1, 120)) if status != "PENDING" else created
        confirmed = status not in ("PENDING",) and not (status == "CANCELLED" and rnd.random() < 0.5)
        orders.append((
            order_id, user_id, status, "DINE_IN" if dine_in else "DELIVERY",
            f"B{rnd.randint(1, 30):02d}" if dine_in else None,
            None if dine_in else "Khách giao hàng",
            None if dine_in else f"09{user_id:08d}",
            None if dine_in else f"{rnd.randint(1, 300)} đường số {rnd.randint(1, 50)}, TP.HCM",
            rnd.choice(["CASH", "BANK_TRANSFER"]) if dine_in else rnd.choice(["COD", "BANK_TRANSFER"]),
            None,
            EMPLOYEE_ID if confirmed else None,
            created + timedelta(minutes=1) if confirmed else None,
            updated if status == "CANCELLED" else None,
            updated if status == "COMPLETED" else None,
            created, updated))
        for food_id in rnd.sample(food_ids, args.items_per_order):
            items.append((order_id, food_id, names[food_id], prices[food_id], rnd.randint(1, 4), created))
        if len(orders) >= 20 * BATCH:
            insert(out, "orders", order_columns, orders)
            insert(out, "order_items", item_columns, items)
            orders, items = [], []
    insert(out, "orders", order_columns, orders)
    insert(out, "order_items", item_columns, items)

    out.write("COMMIT;\nSET unique_checks = 1;\nSET foreign_key_checks = 1;\nANALYZE TABLE foods, orders, order_items;\n")
    if out is not sys.stdout:
        out.close()


if __name__ == "__main__":
    main()
