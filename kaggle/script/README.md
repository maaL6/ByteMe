# Đóng gói và chạy Benchmark ByteMe trên Kaggle CPU

Bộ công cụ trong thư mục này hỗ trợ đóng gói độc lập cả bản Pha 1 và Pha 2 để chạy benchmark đối chứng tuần tự trên Kaggle CPU (`No GPU/TPU`, không dùng Docker), sau đó tổng hợp trực tiếp thành số liệu thực nghiệm và biểu đồ.

**Trạng thái hiện tại:** Đã thực thi hoàn tất trên Kaggle Cloud (`tungbeng/byteme-phase-2-benchmark`, Version 1, `KernelWorkerStatus.COMPLETE`). Kết quả thô, biểu đồ và phân tích được lưu tại [kaggle/results/phase2-final-kaggle/README.md](../results/phase2-final-kaggle/README.md) (tách biệt với bản baseline lịch sử Pha 1 tại [kaggle/results/phase1-baseline/README.md](../results/phase1-baseline/README.md)).

## Cấu trúc tệp

```text
kaggle/
├── results/
│   ├── phase1-baseline/                 # Kết quả lịch sử Pha 1 (commit ed8be73)
│   └── phase2-final-kaggle/             # Kết quả đối chứng Pha 1 vs Pha 2 mới nhất trên Kaggle CPU
│       ├── README.md
│       ├── kaggle_environment_manifest.json
│       ├── kaggle_benchmark_summary.json
│       ├── kaggle_comparison.csv
│       ├── rps_comparison.png
│       ├── p95_p99_latency_comparison.png
│       ├── b6_status_and_b5_sql.png
│       └── phase{1,2}_B{0..7}_{summary.json,k6.txt}
└── script/
    ├── benchmarks/
    │   ├── common.js                    # Tiện ích login & reset token
    │   ├── b0_historical.js             # Kịch bản hỗn hợp lịch sử (500 VUs, 25% login BCrypt)
    │   ├── b1_menu_read.js              # Đọc thực đơn công khai (tối đa 300 VUs)
    │   ├── b2_search_read.js            # Tìm kiếm món ăn công khai
    │   ├── b3_auth.js                   # Đăng nhập BCrypt cost=10
    │   ├── b4_cart.js                   # Đọc/thêm giỏ hàng trên 17 món ACTIVE (tối đa 100 VUs)
    │   ├── b5_order_list.js             # Tra cứu danh sách đơn hàng phân trang
    │   ├── b6_checkout.js               # Đua checkout 20 VUs tranh chấp tồn kho 5 món (14..18)
    │   └── b7_mixed.js                  # Kịch bản hỗn hợp có trọng số
    ├── byteme_kaggle_benchmark.ipynb    # Notebook Kaggle tự động chạy đối chứng Pha 1 vs Pha 2
    └── README.md
```

---

## Quy trình tái lập trên Kaggle CPU

### Bước 1: Đóng gói Kaggle Dataset ở máy cục bộ

Chạy từ thư mục gốc dự án (yêu cầu Git tag `p1-frozen-for-phase2` và JDK 21):

```sh
python scripts/prepare-kaggle-dataset.py
```

Script thực hiện các thao tác:
1. Build `application-phase1.jar` từ git worktree tạm của tag `p1-frozen-for-phase2`.
2. Build `application-phase2.jar` từ mã nguồn Pha 2 hiện tại (kèm `application.jar`).
3. Sao chép `schema.sql`, `seed.sql`, `reset-db.sql` và `kaggle/script/benchmarks/*.js` vào `kaggle/dataset/`.
4. Sinh `kaggle/dataset/SHA256SUMS.txt` để notebook xác minh toàn vẹn trước khi chạy benchmark.

*(Thư mục `kaggle/dataset/` được cấu hình trong `.gitignore` và không đẩy lên GitHub.)*

### Bước 2: Đẩy Dataset và Notebook (Private) lên Kaggle

1. Cập nhật dataset `tungbeng/byteme-phase2-benchmark-dataset` (Private) từ thư mục `kaggle/dataset/`.
2. Cập nhật hoặc chạy notebook [byteme_kaggle_benchmark.ipynb](byteme_kaggle_benchmark.ipynb) trên **Kaggle Notebooks** với cấu hình:
   - **Accelerator:** `None` (CPU 4 vCPU / ~31.3 GiB RAM)
   - **Internet:** `On` (để cài `openjdk-21-jdk-headless`, `mysql-server` và tải `k6 v0.56.0`)
   - **Visibility:** `Private`

### Bước 3: Thu thập và kiểm tra đầu ra

Notebook tự động thực hiện kiểm tra `SHA256SUMS.txt`, sinh khóa RSA 2048-bit tạm thời (xóa trong khối `finally`), chạy tuần tự Pha 1 rồi Pha 2 qua toàn bộ bộ kịch bản:
- Đo N+1 SQL trên `GET /api/orders` (20 warm requests) và xác minh phân trang `b5_pagination_audit`.
- Thực thi `B0` đến `B7` với thống kê đầy đủ `p(90)`, `p(95)`, `p(99)`, `max`, kết hợp audit khóa InnoDB (`Innodb_row_lock_*`) và kiểm toán bảo toàn tồn kho món `14..18` sau `B6`.
- Xóa token JWT khỏi JSON xuất ra và lưu vào `/kaggle/working/kaggle_benchmark_summary.json`, `kaggle_comparison.csv`, `kaggle_environment_manifest.json` cùng các file k6 thô.
