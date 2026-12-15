"""In các truy vấn menu, tìm kiếm và đơn hàng đúng dạng Hibernate gửi (tham số đã thay vào câu SQL).

Dùng: python queries.py before|after. "before" in truy vấn LIKE, "after" in truy vấn FULLTEXT.
"""
import sys
sys.stdout.reconfigure(encoding="utf-8")
U = 100050
ALL = "'PENDING','CONFIRMED','PROCESSING','SHIPPING','COMPLETED','CANCELLED'"
QUEUE = "'PENDING','CONFIRMED','PROCESSING','SHIPPING'"
def orders(user, statuses):
    return (f"select * from orders o where ({user} is null or o.user_id = {user}) and (null is null or o.order_type = null) "
            f"and o.status in ({statuses}) order by o.created_at desc, o.id desc limit 0, 20")
def count(user, statuses):
    return (f"select count(o.id) from orders o where ({user} is null or o.user_id = {user}) and (null is null or o.order_type = null) "
            f"and o.status in ({statuses})")
def like(kw):
    return (f"select * from foods f where f.status = 'ACTIVE' and (null is null or f.category_id = null) "
            f"and (lower(f.name) like lower(concat('%', '{kw}', '%')) escape '!' or lower(f.description) like lower(concat('%', '{kw}', '%')) escape '!') order by f.id")
def ft(kw):
    return (f"select f.* from foods f where match(f.name, f.description) against ('\"{kw}\"' in boolean mode) "
            f"and f.status = 'ACTIVE' and (null is null or f.category_id = null) "
            f"and (lower(f.name) like lower(concat('%', '{kw}', '%')) escape '!' or lower(f.description) like lower(concat('%', '{kw}', '%')) escape '!') order by f.id")
after = sys.argv[1] == "after"
Q = [
 ("Q1 menu, không lọc danh mục", "select * from foods f where f.status = 'ACTIVE' and (null is null or f.category_id = null) order by f.id"),
 ("Q2 menu, danh mục 2", "select * from foods f where f.status = 'ACTIVE' and (2 is null or f.category_id = 2) order by f.id"),
]
for kw in ["phở", "gà", "cơm tấm"]:
    Q.append((f"Q3 tìm kiếm {kw}", ft(kw) if after else like(kw)))
Q += [
 ("Q4 đơn của khách", orders(U, ALL)),
 ("Q5 hàng chờ nhân viên", orders("null", QUEUE)),
 ("Q6a đếm đơn của khách", count(U, ALL)),
 ("Q6b đếm hàng chờ", count("null", QUEUE)),
]
out = ["SET NAMES utf8mb4 COLLATE utf8mb4_0900_as_ci;"]
for name, sql in Q:
    out.append(f"SELECT '=== {name}' AS q;")
    out.append(sql + ";")  # warm-up
    out.append("EXPLAIN FORMAT=TRADITIONAL " + sql + ";")
    out.append("EXPLAIN ANALYZE " + sql + ";")
print("\n".join(out))
