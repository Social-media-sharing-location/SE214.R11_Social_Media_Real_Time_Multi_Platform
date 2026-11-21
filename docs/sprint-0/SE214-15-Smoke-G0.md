# SE214-15 — Bằng chứng smoke test G0 với backend Java

**Kết luận** — Hồ sơ ngày 25/10 ghi nhận luồng đăng nhập → đăng bài riêng tư → tải lại vẫn thấy bài trên backend Java thật. Hồ sơ xác nhận kết quả qua API và feed server. Truy vấn DB trực tiếp và smoke chat realtime là hai mục còn thiếu.

## AC 1 — Đăng nhập, đăng bài và tải lại

| Bước | Kết quả | Bằng chứng |
| --- | --- | --- |
| Đăng nhập | **PASS** | Browser đăng nhập qua Java Gateway và đọc profile của tài khoản kiểm thử. |
| Đăng bài | **PASS** | Tài khoản kiểm thử tạo bài `PRIVATE` với ID tác giả thật. Probe API đọc lại chi tiết bài và feed từ server. |
| Tải lại trang | **PASS** | Browser khôi phục phiên và hiển thị lại bài từ feed lưu ở backend. Báo cáo ghi nội dung thử đã được dọn sau lượt chạy. |
| Đối chiếu trực tiếp trong DB | **Chưa ghi nhận** | Hồ sơ ghi lần đọc qua API/feed. Chưa có kết quả truy vấn trực tiếp trong DB đi kèm. |
| Chat realtime với backend thật | **Chưa xác nhận** | Probe MongoDB Atlas gặp TLS `internal_error`. Kết quả chat hai tài khoản trong hồ sơ là browser fixture. |

## AC 2 — Môi trường, SHA, log và chat live

**Môi trường ghi trong hồ sơ** — Windows · Next.js 16.4.3 · Java/Kafka chạy native · Gateway test `127.0.0.1:18080`. Browser đi qua proxy chuyển tiếp tới Java. Hồ sơ ghi 14 kiểm tra Live API và 5 kiểm tra Browser → Java thật.

**Truy vết lần chạy** — Hồ sơ JSON ghi nhánh `codex/ui-backend-integration`, base `2d64d70`. Biên bản có nhắc commit sửa review `24e8e7e` và ghi lượt đó chưa chạy lại Java live. SHA chính xác của binary trong lượt smoke chưa xuất hiện trong hồ sơ. Commit `af4b3aa795b572fec868a1230e67a6be6e71bdf7` là bản Git đang lưu hồ sơ. JSON dưới đây chứa bản ghi kết quả. Log runtime thô của lần đó chưa tìm thấy trong checkout.

## Nguồn đối chiếu

- [Bản ghi JSON, mục live_core_api, live_browser và live_mongo](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/blob/af4b3aa795b572fec868a1230e67a6be6e71bdf7/docs/verification/2026-10-25-ui-backend-integration.json)
- [Báo cáo phương pháp kiểm tra và giới hạn](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/blob/af4b3aa795b572fec868a1230e67a6be6e71bdf7/docs/reports/2026-10-25-ui-backend-integration.md) · [Nhật ký chạy, mục 11–18](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/blob/af4b3aa795b572fec868a1230e67a6be6e71bdf7/docs/worklogs/2026-10-24-ui-backend-integration.md)

**Lần chạy bổ sung** — ghi SHA đã deploy, ID bài thử và kết quả GET sau reload. Đối chiếu cùng ID qua truy vấn DB chỉ đọc, rồi ghi kết quả chat live riêng. Giữ log đã loại token và dữ liệu tài khoản.
