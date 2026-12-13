# Tài liệu kỹ thuật Pha 2: ByteMe Backend

Thư mục này tập trung toàn bộ đặc tả thiết kế, quyết định kiến trúc, nhật ký thực nghiệm cơ sở, mã nguồn hỗ trợ migration và các báo cáo tổng kết cho giai đoạn 2 trên nhánh `TungBeng`.

## 1. Tài liệu tổng kết và nghiệm thu

- [Báo cáo hoàn thiện phát hành cuối (Release Report)](FINAL_RELEASE_REPORT.md)
- [Checklist nghiệm thu phát hành (Release Checklist)](FINAL_RELEASE_CHECKLIST.md)
- [Báo cáo tổng hợp Pha 1 và Pha 2 (bản học thuật)](ByteMe_Phase1_Phase2_Final_Report.md)
- [Chương bổ sung báo cáo học thuật Pha 2](PHASE2_REPORT_SUPPLEMENT.md)
- [Báo cáo triển khai kỹ thuật Pha 2](PHASE2_IMPLEMENTATION_REPORT.md)
- [Báo cáo kiểm thử và xác minh chất lượng](PHASE2_TEST_REPORT.md)
- [Đối chiếu hiệu năng và tính đúng đắn Pha 1 vs Pha 2](PHASE1_VS_PHASE2_COMPARISON.md)

## 2. Quyết định kiến trúc (ADR)

- [ADR-001: Giao thức đồng thời, khóa dữ liệu và ranh giới giao dịch](adr/ADR-001-concurrency-and-transaction-protocol.md)
- [ADR-002: Hợp đồng cập nhật món ăn và tồn kho của Admin (`ETag` / `If-Match`)](adr/ADR-002-admin-food-inventory-contract.md)
- [ADR-003: Chiến lược Flyway migration, ràng buộc dữ liệu và tối ưu đường đọc](adr/ADR-003-flyway-migration-and-read-optimization.md)
- [ADR-004: Phạm vi trì hoãn (`Idempotency-Key`) và chính sách cấu hình runtime](adr/ADR-004-deferred-scope-and-runtime-policy.md)

## 3. Đặc tả, kiểm toán Pha 1 và vận hành dữ liệu

- [Đặc tả yêu cầu và thiết kế Pha 2](PHASE2_FINAL_REQUIREMENTS_AND_DESIGN_SPEC.md)
- [Tài liệu bàn giao phát triển (Developer Handoff)](PHASE2_DEVELOPER_HANDOFF.md)
- [Báo cáo kiểm toán tranh chấp đồng thời Pha 1 (`C01` đến `C10`)](concurrency-baseline-report.md)
- [Báo cáo đo lường hiệu năng cơ sở Pha 1 (`B0` đến `B7`)](performance-baseline-report.md)
- [Phương pháp luận benchmark](benchmark-methodology.md)
- [Hồ sơ xác định mốc baseline](baseline-manifest.md)
- [Quy trình reset CSDL kiểm thử (`reset-db.sql`)](database-reset-procedure.md)
- [Kịch bản rollback thủ công V2 (`U2`)](migrations/U2__phase2_rollback_manual.sql)

## 4. Dữ liệu thực nghiệm và tài liệu rà soát lịch sử

- Kết quả benchmark cục bộ Pha 2 (`B0` đến `B7`): [benchmarks-local/all_results.json](benchmarks-local/all_results.json)
- [Đối chứng Kaggle CPU ngày 09/12/2026](../../kaggle/results/phase2-final-kaggle/README.md) gồm B0–B7, đối soát SQL và tồn kho, [JSON tổng hợp](../../kaggle/results/phase2-final-kaggle/kaggle_benchmark_summary.json) và [manifest hai JAR](../../kaggle/results/phase2-final-kaggle/kaggle_environment_manifest.json).
- [Kết quả Kaggle lịch sử của Pha 1](../../kaggle/results/phase1-baseline/README.md) thuộc lần đo riêng.
- Hồ sơ thảo luận và đối chiếu đặc tả ban đầu: [Kế hoạch phạm vi `00-handoff.md`](00-handoff.md), [Nhật ký rà soát đặc tả](PHASE2_SPEC_REVIEW_LOG.md), [Bản nháp đánh giá V1](PHASE2_SPEC_REVIEW_V1.md)
