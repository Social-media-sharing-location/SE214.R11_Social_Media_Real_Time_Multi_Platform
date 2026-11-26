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
- SHARE để chia sẻ, REVIEW để chấm sao và đánh giá; Công khai hoặc Bạn bè.
- Điểm REVIEW = 50% điểm tác giả + 50% điểm cộng đồng; điểm Place trọng số log₂.
- Tương tác xã hội quanh địa điểm: kết bạn, theo dõi, Block, bình luận, reaction, Fanpage chính thức.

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
- `post-service`: Place, đề xuất, SHARE/REVIEW, điểm — PostgreSQL + Flyway; outbox phát sự kiện qua Kafka.
- Feed, Notification (MongoDB), Media (object storage private, kiểm quyền theo bài), Chat (WebSocket STOMP).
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

**Nội dung** (cập nhật theo bảng mục 2 ở T-1)
- P0 chưa có: `⟨ví dụ: 12 thuộc tính và bộ lọc (#78–#80), Fanpage phản hồi REVIEW (#82), xử lý báo cáo (#86), yêu cầu tin nhắn (#84–#85); giao diện /proposals nếu chưa gỡ gate preview (#92/#93)⟩`.
- P0 chỉ có kiểm thử tự động, chưa chạy live: `⟨…⟩`.
- P1 chưa làm: gộp Place trùng (#99), tranh chấp Fanpage (#100), bài quảng bá (#101), dashboard nâng cao (#102), bộ lọc giá và khu vực (#105). Giao diện lưu bài viết (#104, PR #122) và thông báo tiếp quản Place (#103, PR #116) đang review — chỉ nêu là "đã có" nếu đã merge.

**Ghi chú người nói** (Trường Sơn): nói thẳng phần thiếu; không demo phần này.

## Slide 12 — Hỏi đáp

**Nội dung**: link repo, SRS v1.4, OpenAPI PB-02, biên bản nghiệm thu `docs/`.
