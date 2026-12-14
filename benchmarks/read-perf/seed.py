"""Emit deterministic benchmark fixtures after db/seed.sql has been loaded."""

from datetime import datetime, timedelta


def sql(value):
    if value is None:
        return "NULL"
    if isinstance(value, int):
        return str(value)
    return "'" + str(value).replace("'", "''") + "'"


def insert(table, columns, rows):
    batch = []
    for row in rows:
        batch.append("(" + ", ".join(map(sql, row)) + ")")
        if len(batch) == 500:
            print(f"INSERT INTO {table} ({columns}) VALUES\n" + ",\n".join(batch) + ";")
            batch.clear()
    if batch:
        print(f"INSERT INTO {table} ({columns}) VALUES\n" + ",\n".join(batch) + ";")


KEYWORDS = ("phở", "bún", "cơm", "gỏi", "bánh", "chè", "súp", "cháo", "trà", "cà phê")
STATUSES = ("PENDING", "CONFIRMED", "PROCESSING", "SHIPPING", "COMPLETED", "CANCELLED")
START = datetime(2026, 10, 1)
PASSWORD_HASH = "$2b$10$G62Lilvg88zuj9uaBhyVS.6353AW89LP/D3PEnYridbRObApk.MfW"


def order_rows():
    for i in range(1, 49_993):
        status = STATUSES[i % len(STATUSES)]
        delivery = i % 2 == 1
        created = START + timedelta(seconds=i * 10)
        confirmed = created + timedelta(seconds=1) if status not in ("PENDING", "CANCELLED") else None
        completed = created + timedelta(seconds=2) if status == "COMPLETED" else None
        cancelled = created + timedelta(seconds=2) if status == "CANCELLED" else None
        yield (100_000 + i, 10_000 + i % 4_992, status, "DELIVERY" if delivery else "DINE_IN",
               None if delivery else "B05", f"Khách {i}" if delivery else None,
               "0900000004" if delivery else None, "Hà Nội" if delivery else None,
               "COD" if delivery else "CASH", 2 if confirmed else None, confirmed, cancelled,
               completed, created, completed or cancelled or confirmed or created)


def main():
    print("SET NAMES utf8mb4;\nSET time_zone = '+00:00';\nSTART TRANSACTION;")
    insert("users", "id, full_name, email, phone, password_hash",
           ((10_000 + i, f"Khách {i}", f"bench{i}@byteme.example", f"091{i:07}", PASSWORD_HASH)
            for i in range(4_992)))
    insert("foods", "id, category_id, name, description, price, stock_quantity",
           ((10_000 + i, i % 6 + 1, f"{KEYWORDS[i % len(KEYWORDS)]} {i}",
             f"Món thử nghiệm, đợt {i % 9}", 20_000 + 500 * (i % 100), 100)
            for i in range(982)))
    insert("orders", "id, user_id, status, order_type, table_number, recipient_name, shipping_phone, "
           "shipping_address, payment_method, confirmed_by, confirmed_at, cancelled_at, completed_at, "
           "created_at, updated_at", order_rows())
    insert("order_items", "order_id, food_id, food_name, unit_price, quantity",
           ((100_000 + i, 10_000 + food, f"{KEYWORDS[food % len(KEYWORDS)]} {food}",
             20_000 + 500 * (food % 100), 1 + i % 3)
            for i in range(1, 49_993)
            for food in (i % 982, (i + 1) % 982, (i + 2) % 982)))
    print("COMMIT;")


if __name__ == "__main__":
    main()
