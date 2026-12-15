"""Các truy vấn menu, tìm kiếm và đơn hàng đúng dạng Hibernate gửi (tham số đã thay vào câu SQL).

measure.py gọi build_queries(). Chạy trực tiếp để in câu SQL: python queries.py before|after.
"before" in truy vấn LIKE, "after" in truy vấn FULLTEXT.
"""
import argparse
import sys

CUSTOMER_ID = 100050
ALL = "'PENDING','CONFIRMED','PROCESSING','SHIPPING','COMPLETED','CANCELLED'"
QUEUE = "'PENDING','CONFIRMED','PROCESSING','SHIPPING'"


def optional_filter(column, value=None):
    """Bộ lọc tùy chọn `(:x is null or cột = :x)` của repository, sau khi thay tham số.

    Không truyền value nghĩa là không lọc: điều kiện thành `(null is null or cột = null)`, luôn đúng.
    Giữ nguyên dạng này thay vì bỏ đi, vì nó ảnh hưởng tới cách MySQL chọn index và là câu app thật sự chạy.
    """
    literal = "null" if value is None else value
    return f"({literal} is null or {column} = {literal})"


def order_filter(user_id, statuses):
    return (f"from orders o where {optional_filter('o.user_id', user_id)} "
            f"and {optional_filter('o.order_type')} and o.status in ({statuses})")


def order_page(user_id, statuses):
    return f"select * {order_filter(user_id, statuses)} order by o.created_at desc, o.id desc limit 0, 20"


def order_count(user_id, statuses):
    return f"select count(o.id) {order_filter(user_id, statuses)}"


def menu(category_id=None):
    return f"select * from foods f where f.status = 'ACTIVE' and {optional_filter('f.category_id', category_id)} order by f.id"


def search(keyword, fulltext):
    match = f"match(f.name, f.description) against ('\"{keyword}\"' in boolean mode) and " if fulltext else ""
    like = f"like lower(concat('%', '{keyword}', '%')) escape '!'"
    return (f"select f.* from foods f where {match}f.status = 'ACTIVE' and {optional_filter('f.category_id')} "
            f"and (lower(f.name) {like} or lower(f.description) {like}) order by f.id")


def build_queries(version):
    """Danh sách (tên, câu SQL không có dấu chấm phẩy) cho schema 'before' hoặc 'after'."""
    if version not in ("before", "after"):
        raise ValueError(f"version phải là before hoặc after, không phải {version!r}")
    return [
        ("Menu, không lọc danh mục", menu()),
        ("Menu, danh mục 2", menu(2)),
        *[(f"Tìm kiếm {keyword}", search(keyword, version == "after")) for keyword in ("phở", "gà", "cơm tấm")],
        ("Đơn của khách", order_page(CUSTOMER_ID, ALL)),
        ("Hàng chờ nhân viên", order_page(None, QUEUE)),
        ("Đếm đơn của khách", order_count(CUSTOMER_ID, ALL)),
        ("Đếm hàng chờ", order_count(None, QUEUE)),
    ]


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="In các câu SQL dùng để đo.")
    parser.add_argument("version", choices=["before", "after"])
    sys.stdout.reconfigure(encoding="utf-8")
    for name, sql in build_queries(parser.parse_args().version):
        print(f"-- {name}\n{sql};")
