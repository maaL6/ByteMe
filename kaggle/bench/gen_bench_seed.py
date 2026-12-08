"""Sinh kaggle/bench/bench-seed.sql: 2.000 khách benchmark, mỗi người một hash BCrypt cost 10 riêng.
Chạy: pip install bcrypt && python kaggle/bench/gen_bench_seed.py"""
import bcrypt, multiprocessing as mp, os
PW=b"ByteMeDemo!2026"
def h(n): return bcrypt.hashpw(PW, bcrypt.gensalt(rounds=10, prefix=b"2b")).decode()
if __name__=="__main__":
    N=2000
    with mp.Pool() as p: hashes=p.map(h, range(N))
    assert all(len(x)==60 and bcrypt.checkpw(PW,x.encode()) for x in hashes[:5])
    rows=[f"    ({1000+n}, 'Khách benchmark {n}', 'cust{n}@bench.byteme.example', '091{n:07d}', '{hashes[n-1]}', 'CUSTOMER', 'ACTIVE', '2026-11-01 00:00:00', '2026-11-01 00:00:00')" for n in range(1,N+1)]
    out=open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'bench-seed.sql'), 'w', encoding='utf-8')
    out.write("""-- Dữ liệu bổ sung cho benchmark pha 2, nạp SAU schema.sql + seed.sql.
-- 2.000 khách hàng cust1..cust2000@bench.byteme.example (id 1001..3000), mật khẩu demo ByteMeDemo!2026.
-- MỖI tài khoản có hash BCrypt cost 10 với salt riêng (sinh bởi kaggle/bench/gen_bench_seed.py), để
-- kịch bản nhiều người dùng phản ánh đúng chi phí đăng nhập thật (không dùng chung một hash).
-- Tồn kho các món đang bán được nâng lên lớn để kịch bản checkout không hết hàng giữa chừng.
SET NAMES utf8mb4 COLLATE utf8mb4_0900_as_ci;
SET time_zone = '+00:00';
START TRANSACTION;

INSERT INTO `users` (`id`, `full_name`, `email`, `phone`, `password_hash`, `role`, `status`, `created_at`, `updated_at`)
VALUES
""")
    out.write(",\n".join(rows)+";\n\nUPDATE `foods` SET `stock_quantity` = 10000000 WHERE `status` = 'ACTIVE';\n\nCOMMIT;\n")
