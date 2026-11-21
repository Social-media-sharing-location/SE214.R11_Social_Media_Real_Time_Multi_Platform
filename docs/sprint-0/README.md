# Bộ tài liệu Sprint 0 SE214

Đối chiếu ngày **21/11/2026**: có đủ **12 tệp tài liệu cho 11 task** trong Sprint 0 trên Jira; cả 11 task đang Done. Đây là bản lưu tài liệu theo phiên bản, kèm đối chiếu hiện hành. Trạng thái Done trên Jira và sự hiện diện của tệp không tự xác nhận mọi AC runtime đã PASS.

| Mã PB trong bộ tài liệu | Jira | Nội dung | Tệp có trong gói |
| --- | --- | --- | --- |
| PB-01 | [SE214-11](https://edison001002019.atlassian.net/browse/SE214-11) | Kiến trúc D-06 | [PB-01_Kien_truc_D06.md](PB-01_Kien_truc_D06.md) |
| PB-02 | [SE214-12](https://edison001002019.atlassian.net/browse/SE214-12) | OpenAPI và rà hợp đồng | [PB-02_OpenAPI.json](PB-02_OpenAPI.json), [PB-02_Ra_soat_API_Contract.md](PB-02_Ra_soat_API_Contract.md) |
| PB-04 | [SE214-14](https://edison001002019.atlassian.net/browse/SE214-14) | Môi trường native | [SE214-14-Nghiem-thu-Native.md](SE214-14-Nghiem-thu-Native.md) |
| PB-05 | [SE214-15](https://edison001002019.atlassian.net/browse/SE214-15) | Smoke G0 | [SE214-15-Smoke-G0.md](SE214-15-Smoke-G0.md) |
| PB-06 | [SE214-16](https://edison001002019.atlassian.net/browse/SE214-16) | Rà soát Next.js | [SE214-16-Kiem-tra-Nextjs.md](SE214-16-Kiem-tra-Nextjs.md) |
| PB-07 | [SE214-17](https://edison001002019.atlassian.net/browse/SE214-17) | Báo cáo tiến độ | [Baocaotiendo.pdf](Baocaotiendo.pdf) |
| PB-08 | [SE214-18](https://edison001002019.atlassian.net/browse/SE214-18) | SRS v1.4 | [PB-08_SRS_v1.4_Ban_sach.docx](PB-08_SRS_v1.4_Ban_sach.docx) |
| PB-57 | [SE214-67](https://edison001002019.atlassian.net/browse/SE214-67) | Phân vai | [PB-57_Bien_ban_phan_vai.docx](PB-57_Bien_ban_phan_vai.docx) |
| PB-58 | [SE214-68](https://edison001002019.atlassian.net/browse/SE214-68) | Sprint Plan | [PB-58_Sprint_Plan.docx](PB-58_Sprint_Plan.docx) |
| PB-61 | [SE214-71](https://edison001002019.atlassian.net/browse/SE214-71) | Ma trận truy vết | [PB-61_Ma_tran_truy_vet_v1.4_Ban_sach.docx](PB-61_Ma_tran_truy_vet_v1.4_Ban_sach.docx) |
| PB-62 | [SE214-72](https://edison001002019.atlassian.net/browse/SE214-72) | Checklist AC và test case | [PB-62_Checklist_AC_Test_Cases_v1.4_Ban_sach.docx](PB-62_Checklist_AC_Test_Cases_v1.4_Ban_sach.docx) |

Mã PB là nhãn truy vết trong bộ tài liệu; không đồng nhất với số GitHub Issue. Ví dụ GitHub Issue #17 hiện là công việc CI SE214-78, không phải PB-17.

## Cách sử dụng

1. Đọc [kết quả rà soát và đối chiếu hiện hành](DOI_CHIEU_SPRINT_0_2026-11-21.md) cùng các tệp gốc. Phụ lục này ghi phân công mới và những điểm bằng chứng còn mở.
2. Dùng SRS v1.4 làm baseline nghiệp vụ; ma trận truy vết và checklist định nghĩa yêu cầu/test case, không phải kết quả chạy test.
3. Dùng Assignee và Sprint trên Jira để thực hiện công việc hiện tại. PB-57/PB-58 là bản lịch sử ngày 15/11; Sprint Plan chưa có SE214-78 và còn ghi một số task chưa gán.

Các tài liệu kỹ thuật được giữ theo SHA/mốc hồ sơ của chúng; không đổi ngày kiểm thử cũ thành ngày rà soát. Báo cáo tiến độ PDF là bản lưu; bằng chứng nộp đúng kênh/ngày cần được quản lý trên Jira. Các tên nguồn `SE214_SRS_Hoan_Thien.docx` trong hồ sơ kỹ thuật là tên lịch sử; SRS v1.4 đóng gói ở đây có tên `PB-08_SRS_v1.4_Ban_sach.docx`.

Bộ này không bao gồm SE214-13 (migration) hoặc SE214-78 (CI), vì hai task thuộc Sprint 1 ở thời điểm đối chiếu.

[SHA256SUMS.txt](SHA256SUMS.txt) chứa checksum của các tệp trong thư mục, trừ chính manifest. PDF và năm DOCX được giữ nguyên byte từ thư mục người dùng cung cấp.
