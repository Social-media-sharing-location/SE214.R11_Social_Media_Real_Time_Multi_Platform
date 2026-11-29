# SE214-53 — Nội dung slide nghiệm thu

Nội dung từng slide cho buổi nghiệm thu, đi kèm [kịch bản demo](SE214-53-kich-ban-demo.md). Mỗi slide có phần **Nội dung** (đưa lên slide) và **Ghi chú người nói**. Các ô `⟨…⟩` phải điền bằng số liệu thật ở T-1; không điền thì bỏ dòng đó, không ước lượng.

---

## Slide 1 — Tiêu đề

**Nội dung**
- SE214 — Mạng xã hội khám phá, chia sẻ và đánh giá địa điểm
- Nhóm Social-media-sharing-location · SE214.R11 · Nghiệm thu Sprint 3 (07/12/2026)

**Ghi chú người nói** (Trường Sơn): giới thiệu nhóm, thời lượng 25 phút demo + hỏi đáp.

## Slide 2 — Bài toán và phạm vi

**Nội dung**
- Tìm Place theo chi nhánh; chưa có thì đề xuất có ảnh và ghim bản đồ.
- SHARE để chia sẻ, REVIEW để chấm sao, chấm 12 thuộc tính chuyên sâu (Ưu/Nhược điểm); Công khai hoặc Bạn bè.
- Điểm REVIEW = 50% điểm tác giả + 50% điểm cộng đồng; điểm Place trọng số log₂.
- Tương tác xã hội quanh địa điểm: kết bạn, theo dõi, Block, bình luận, reaction, thông báo theo quyền, Fanpage chính thức và kiểm duyệt.

**Ghi chú người nói**: căn cứ SRS v1.4; P0 là phạm vi nghiệm thu, P1 nêu ở slide giới hạn.

## Slide 3 — Thành viên và vai trò

| Thành viên | Vai trò |
|---|---|
| Nguyễn Hữu Trường Sơn | Product Owner |
| Tú | Tech Lead / Scrum Master |
| Tiến Sơn | PM / BA / QA |
| Minh Hoàng | Developer (Place, Fanpage, Admin) |
| Thiên Sơn | Developer (Frontend) |
| Minh | DevOps |

## Slide 4 — Kiến trúc

**Nội dung**
- Next.js (Cloudflare Workers) → API Gateway (rate limiting, `X-Trace-Id`) → 11 service Spring Boot.
- `post-service`: Place, đề xuất, SHARE/REVIEW, điểm, 12 thuộc tính, phản hồi Fanpage — PostgreSQL + Flyway (`V1`–`V7`); outbox phát sự kiện qua Kafka.
- Feed, Notification (MongoDB), Media (object storage private, kiểm quyền theo bài), Chat (WebSocket STOMP), Moderation (kiểm duyệt & audit).
- Eureka, Config Server; CI GitHub Actions cho frontend và backend.

**Ghi chú người nói** (Tú): một hình kiến trúc; nhấn vào quyết định D-06 (Place/Review chung `post-service`).

## Slide 5 — Luồng nghiệp vụ chính

**Nội dung**: sơ đồ Tìm Place → (có) đăng SHARE/REVIEW → trang Place; (chưa có) đề xuất → bài chờ → Admin duyệt/từ chối → đăng hoặc loại bài chờ và thông báo tác giả.

## Slide 6 — Demo (chuyển sang môi trường demo)

**Nội dung**: danh sách bước 1–12 của kịch bản, đánh dấu bước sẽ demo live.

**Ghi chú người nói**: nếu chuyển sang môi trường dự phòng B hoặc video C, nói rõ lý do và mức đang dùng.

## Slide 7 — Quyền riêng tư

**Nội dung**
| Người xem | REVIEW Công khai | REVIEW Bạn bè | Ảnh/video bài Bạn bè qua URL |
|---|---|---|---|
| Tác giả | Đầy đủ | Đầy đủ | Xem được |
| Bạn bè | Đầy đủ | Đầy đủ | Xem được |
| Người theo dõi / người lạ | Đầy đủ | Ẩn danh, chỉ đọc (chỉ trong danh sách Place) | 404 |
| Bị Block (một trong hai chiều) | Không thấy | Không thấy | 404 |

## Slide 8 — Chức năng P0 đã chạy

**Nội dung**: các dòng "Đã merge" ở mục 2 của kịch bản demo, sau khi đối chiếu lại ở T-1. Ghi tầng bằng chứng (Live/Auto) cho từng dòng.

## Slide 9 — Kiểm thử

**Nội dung**
- Commit nghiệm thu: `⟨SHA được gắn tag v1.0⟩` · run CI `⟨id⟩`.
- Backend: `⟨số test⟩` test, `⟨số lỗi⟩` lỗi, test PostgreSQL/MongoDB thật: `⟨có/không⟩`.
- Frontend: unit `⟨x/y⟩`, Chrome E2E `⟨x/y nhóm⟩`.
- Hồi quy tích hợp toàn hệ thống (#90): `⟨kết quả⟩`.
- Smoke live sau deploy: `⟨các luồng đạt / không đạt⟩`.

**Ghi chú người nói** (Tiến Sơn): chỉ đọc số liệu có link run CI.

## Slide 10 — Triển khai và phương án rollback

**Nội dung**
- Môi trường: `⟨production Azure (#93) hoặc môi trường đang dùng⟩`.
- Rollback: đưa pointer `latest.json` backend về revision trước (Azure VM) và rollback Cloudflare Workers frontend (`wrangler rollback` / redeploy revision trước); các migration Flyway hiện có không xóa hay đổi tên bảng/cột nên bản cũ vẫn đọc được schema mới (kiểm tra lại migration bổ sung trước khi gắn tag).
- Release notes và tag: #96.

## Slide 11 — Giới hạn và phần còn thiếu

**Nội dung** (cập nhật theo bảng mục 2 tại `main` `33a7e7f` và đối chiếu lại ở T-1)
- P0 còn ở PR mở / chưa merge trên `main` (`33a7e7f`): bộ lọc thuộc tính & tiện ích Phase 2 (`#80`, PR #135), UI Fanpage Phase 2 phản hồi REVIEW & hồ sơ tự khai báo (`#83`, PR #136), UI Chat & hộp yêu cầu tin nhắn (`#85`, PR #134), gỡ cờ preview `/proposals` (`#92`, PR #140), review bảo mật tổng thể G4 (`#88`) và sửa lỗi P0 backend (`#91`).
- P0 đã có kiểm thử tự động nhưng chưa chạy live: môi trường production Azure (`#93`, PR #137), E2E 7 chặng G5 (`#90`, PR #138), smoke live Google Maps API key thật và kiểm thử MongoDB/MinIO thật (10 ca đang skip trên CI), đặc biệt Chat P0 (`AT-35`–`AT-37`, `NFR-12`).
- P1 ngoài phạm vi MVP P0: chưa triển khai gộp Place trùng (`#99`), tranh chấp Fanpage (`#100`), bài quảng bá (`#101`), bộ lọc giá và khu vực (`#105`); đang mở PR cho dashboard quản trị nâng cao (`#102`, PR #141) và thông báo tiếp quản Place (`#103`, PR #116 Draft). Giao diện lưu bài viết (`#104`, PR #122) đã merge vào `main` nhưng giữ tách biệt khỏi điều kiện nghiệm thu MVP P0 theo kế hoạch Sprint.

**Ghi chú người nói** (Trường Sơn): nói thẳng phần thiếu; không demo phần này.

## Slide 12 — Hỏi đáp

**Nội dung**: link repo, SRS v1.4, OpenAPI PB-02, biên bản nghiệm thu `docs/`.
