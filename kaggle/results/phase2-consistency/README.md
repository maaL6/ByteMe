# Kết quả Người 3 — Nhất quán luồng ghi (mũi E)

Thư mục này chứa bảng số trước/sau cho 5 lỗi đồng thời, theo mẫu trong `docs/2026.md`.

Nguồn số liệu:
- **Trước (baseline):** chạy lại từ tag `phase1-final` với kịch bản `checkout-contention` (kịch bản mới của Người 1), 3 lần, lấy trung vị.
- **Sau:** cùng cấu hình Kaggle CPU (4 vCPU, 30 GB RAM), cùng seed, cùng kịch bản, sau các commit trong nhánh `phase2/consistency`.

| Cải tiến | Mã | P95 checkout (ms) trước | P95 checkout (ms) sau | Lỗi checkout (%) trước | Lỗi checkout (%) sau |
| --- | --- | --- | --- | --- | --- |
| Trừ kho nguyên tại + khóa tuần tự | E1/E5 | | | | |
| Hủy đơn có điều kiện | E2 | | | | |
| @Version trên Food | E3 | | | | |
| Khóa giỏ khi checkout | E4 | | | | |

Chứng minh code (Testcontainers + ExecutorServer, src/test/java/org/example/consistency/): các test đồng thời **fail trên phase1-final** và **pass sau khi sửa** — xem `docs/phase2/ADR-03-nhat-quan-luu-ghi.md`.

Cách chạy k6: tham khảo notebook `kaggle/script/byteme_kaggle_benchmark.ipynb` (kịch bản `checkout-contention`: 200 VU cùng mua một món còn 50 suất; kỳ vọng đúng 50 đơn thành công, kho về 0).
