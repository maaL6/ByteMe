"""Compare LIKE and FULLTEXT on a disposable copy without changing the API."""

import json
import os
import subprocess
import uuid


CASES = (("phở", None), ("PHỞ", 1), ("bún", None), ("cà phê", 2),
         ("ở", None), ("%", None), ("_", None), ("!", None), ("món thử", 2))


def mysql(statement):
    process = subprocess.run(
        ["mysql", "--protocol=tcp", "--batch", "--skip-column-names", "--raw",
         "--default-character-set=utf8mb4",
         "-h", os.environ.get("BYTEME_DB_HOST", "127.0.0.1"),
         "-P", os.environ.get("BYTEME_DB_PORT", "13306"),
         "-u", os.environ.get("BYTEME_DB_USER", "byteme_perf"),
         os.environ.get("BYTEME_DB_NAME", "byteme_perf")],
        input=statement, text=True, capture_output=True,
    )
    if process.returncode:
        raise RuntimeError(process.stderr.strip())
    return process.stdout


def utf8(text):
    return f"CONVERT(0x{text.encode('utf-8').hex()} USING utf8mb4) COLLATE utf8mb4_0900_as_ci"


def compare(table, keyword, category_id):
    scope = "status = 'ACTIVE'"
    if category_id is not None:
        scope += f" AND category_id = {category_id}"

    escaped = keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_")
    pattern = utf8(f"%{escaped}%")
    like = (f"SELECT id FROM {table} WHERE {scope} AND (LOWER(name) LIKE LOWER({pattern}) ESCAPE '!' "
            f"OR LOWER(description) LIKE LOWER({pattern}) ESCAPE '!') ORDER BY id")
    fulltext = (f"SELECT id FROM {table} WHERE {scope} AND MATCH(name, description) "
                f"AGAINST ({utf8(keyword)} IN BOOLEAN MODE) ORDER BY id")

    expected = mysql(like).splitlines()
    candidate = mysql(fulltext).splitlines()
    return {
        "query": keyword,
        "categoryId": category_id,
        "identical": expected == candidate,
        "likeCount": len(expected),
        "fulltextCount": len(candidate),
        "missing": len(set(expected) - set(candidate)),
        "extra": len(set(candidate) - set(expected)),
        "likePlan": mysql("EXPLAIN ANALYZE " + like).strip(),
        "fulltextPlan": mysql("EXPLAIN ANALYZE " + fulltext).strip(),
    }


def main():
    # This table is isolated from the API and other concurrent experiments.
    table = f"bench_food_search_{uuid.uuid4().hex[:12]}"
    mysql(f"CREATE TABLE {table} LIKE foods")
    try:
        mysql(f"INSERT INTO {table} SELECT * FROM foods; "
              f"INSERT INTO {table} (category_id, name, description, price) "
              "VALUES (1, 'Món 100%', 'mô_tả!', 10000); "
              f"ALTER TABLE {table} ADD FULLTEXT INDEX ft_bench_food (name, description) WITH PARSER ngram;")
        for keyword, category_id in CASES:
            print(json.dumps(compare(table, keyword, category_id), ensure_ascii=False))
    finally:
        mysql(f"DROP TABLE {table}")


if __name__ == "__main__":
    main()
