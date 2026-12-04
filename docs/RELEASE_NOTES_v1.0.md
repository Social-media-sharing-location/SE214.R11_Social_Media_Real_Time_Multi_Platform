# SE214 v1.0 — Ghi chú phát hành (BẢN NHÁP)

> **Bản nháp, chưa phát hành.** Chỉ chuyển thành bản chính thức khi đủ điều kiện ở [quy trình phát hành](SE214-55-phat-hanh-v1.0.md). Trước khi chạy `gh release create`, phải gỡ nhãn `(BẢN NHÁP)`, xóa khối ghi chú này và điền hết toàn bộ ô `⟨…⟩` bằng số liệu thực tế của commit được gắn tag.

| Mục | Giá trị |
|---|---|
| Phiên bản | v1.0 |
| Commit | `⟨SHA⟩` |
| Ngày phát hành | `⟨dd/mm/yyyy⟩` |
| Run CI | `⟨link run ci-cd.yml⟩` |
| Artifact publish backend (CI) | `⟨artifact backend-release-evidence-SHA (release-gate.json, release-evidence.json — PENDING_VM_VERIFICATION)⟩` |
| Biên bản xác minh VM sau deploy | `⟨verified-release-evidence.json — deployment_status: PASS, health: UP, active_revision: SHA⟩` |
| Deployment Frontend | `⟨Cloudflare Workers version/deployment ID của SHA⟩` |
| Môi trường | `⟨URL production/staging⟩` |
| Ma trận hồi quy | `⟨link #90⟩` |

## Chức năng P0 trong bản phát hành

Danh sách dưới đây là các chức năng P0 đã merge vào `main` tính đến commit `33a7e7f` (28/11/2026). Trước khi phát hành, đối chiếu lại với kết quả E2E live của ma trận #90: dòng nào Fail hoặc chưa chạy live phải giữ ở mục "Hạn chế".

**Tài khoản**
- Đăng ký bằng email và số điện thoại; kiểm trạng thái tài khoản khi cấp token.
- Quên/đổi mật khẩu bằng OTP qua email.
- Giữ phiên khi refresh token gặp lỗi tạm thời và áp dụng exponential backoff (`TD-FE-01`, PR #123).

**Địa điểm**
- Danh mục 3 lĩnh vực và Place theo chi nhánh.
- Tìm Place theo tên hoặc địa chỉ, không phân biệt dấu; bộ lọc Place Phase 1 theo `q`, `categoryId`, `minRating` (PR #125, thuộc #80).
- Đề xuất Place có ảnh và ghim tọa độ trên Google Maps.
- Admin duyệt/từ chối đề xuất; bài gắn đề xuất được đăng hoặc loại theo quyết định, có thông báo khi bài bị loại.
- Trang chi tiết Place: ghim bản đồ, nút Chỉ đường, danh sách bài theo quyền xem.
- Quy tắc Place tạm đóng và đóng vĩnh viễn.

**SHARE, REVIEW và 12 Thuộc tính**
- SHARE/REVIEW bắt buộc gắn Place hoặc đề xuất đang chờ; chế độ Công khai/Bạn bè, chỉ nâng quyền một chiều.
- Điểm REVIEW P = 50% điểm tác giả + 50% điểm cộng đồng; điểm Place trọng số log₂.
- Cooldown 30 ngày cho REVIEW mới cùng Place; SHARE và REVIEW tối đa 2 lượt sửa.
- 12 thuộc tính chuyên sâu (4 thuộc tính/lĩnh vực MVP, `V6_1__seed_place_attributes.sql`, PR #128 / #78) và thẻ hiển thị Ưu/Nhược điểm (`>50%`, mặc định ≤5 Ưu & ≤2 Nhược, nút `+` mở rộng, PR #124 / #79).
- REVIEW Bạn bè hiển thị ẩn danh, chỉ đọc với người ngoài.
- Ảnh/video bài Bạn bè được bảo vệ khi truy cập bằng URL.

**Xã hội, Fanpage, Chat và Kiểm duyệt**
- Kết bạn, theo dõi, Block; Block áp dụng xuyên module ở backend.
- Bình luận, reaction, Feed theo dõi; thông báo theo quyền tại thời điểm xem và chống trùng khi giao lại sự kiện (PR #113, #89).
- Hồ sơ cá nhân và ma trận truy cập.
- Xác minh Fanpage 1:1 theo chi nhánh (PR #54), giao diện Fanpage Phase 1 (PR #109, #83) và backend Fanpage phản hồi REVIEW (`V7__fanpage_review_replies.sql`), phân quyền vai trò & hồ sơ tự khai báo (PR #131, #82).
- Backend yêu cầu tin nhắn từ người lạ/Fanpage và bảo vệ WebSocket STOMP (PR #130 / #84, bộ kiểm thử G4 PR #133 / #87).
- Xử lý báo cáo vi phạm, khóa tài khoản và nhật ký kiểm duyệt quản trị (`moderation-service`, PR #129 / #86).

**Vận hành & Kiểm thử**
- Rate limiting và envelope lỗi tại API Gateway, `X-Trace-Id`, giám sát.
- CI kiểm tra PR cho frontend và backend; bộ đóng gói và kiểm tra phát hành backend; bộ kiểm thử tích hợp Cổng G2 (PR #77), G3 (PR #132, #81) và G4 (PR #133, #87).

`⟨Bổ sung các PR P0 merge sau commit 33a7e7f (28/11/2026) như #80 Phase 2 (PR #135), #83 Phase 2 (PR #136), #85 UI Chat (PR #134), #92 gỡ gate /proposals (PR #140), #88, #91 khi đã merge và Pass E2E ở #90.⟩`

## Hạn chế (P0 chưa có hoặc chưa kiểm thử live)

Cập nhật theo `origin/main` (`33a7e7f`, `28/11/2026`) và kết quả hiện hành của ma trận hồi quy `#90` (PR `#138`):

- **Bộ lọc Place Phase 2 (`attributeIds`, `amenityIds`):** đang mở **PR #135** (`#80`); trên `main` hiện trả `400` theo rào tạm thời (`TC-N04` `BLOCKED`).
- **Giao diện Fanpage Phase 2 (phản hồi REVIEW, vai trò, hồ sơ tự khai báo):** backend (`#82`, PR #131) đã merge nhưng UI hoàn chỉnh đang mở **PR #136** (`#83`); chưa có smoke live trên môi trường thật.
- **Giao diện Chat & hộp yêu cầu tin nhắn (`#85`):** đang mở **PR #134**. Backend Chat (`#84`, PR #130 & `#87`, PR #133) đã merge và `G4ChatStompLiveAcceptanceTest` đã xác minh cục bộ **3/3 PASS** trên `33a7e7f` sau fix `2aa1d81`/`bf2a455`, nhưng chưa re-run CI (do quota Actions tổ chức) và chưa có smoke live trên MongoDB/backend thật (`AT-35`–`AT-37` giữ `BLOCKED` theo `NFR-12`).
- **Giao diện `/proposals` và `/proposals/admin`:** hiện bị chặn bởi cờ build-time `NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW`; bản sửa gỡ cờ đang mở tại **PR #140** (`#92`), cần merge trước khi phát hành chính thức (hoặc ghi rõ nếu luồng #4 chỉ kiểm tra qua API).
- **Review bảo mật tổng thể G4 (`#88`) và sửa lỗi P0 backend (`#91`):** đang mở — cần chốt 2 điểm mở Privacy từ PR `#74`, `TD-FE-02` (hủy Follow 2 chiều nguyên tử khi Block), `TD-POST-04` (`summaryVersion` khi xóa cứng) và `TD-POST-05`.
- **Kết quả hồi quy `#90` (PR `#138`) và kiểm thử live:** CI GitHub Actions đã xác minh **48/50 AT PASS** (2 AT `AT-35`/`AT-36` chờ re-run CI do hạn mức Actions tổ chức; cục bộ `33a7e7f` đạt 15/15 module Maven `BUILD SUCCESS`, 445/445 unit & 16/16 Chrome E2E PASS). Toàn bộ **50/50 AT ở tầng E2E live trên hạ tầng thật** vẫn đang `BLOCKED` chờ bật VM Azure (`#93`, PR #137), Google Maps API key thật (`AT-42`, `AT-45`, `AT-46`) và chạy bù **10 ca tích hợp MongoDB/MinIO đang `skipped` trên CI** (`LegacyPostMediaMigrationMinioTest`: 1, `PostDiscardedMongoTest`: 3, `NotificationOwnershipMongoTest`: 3, `ChatRequestStompSmokeTest`: 3).

## Chức năng P1 chưa có trong v1.0

Gộp địa điểm trùng (#99), tranh chấp và chuyển quyền Fanpage (#100), bài quảng bá/ưu đãi/sự kiện của Fanpage (#101), bộ lọc giá và khu vực (#105) chưa triển khai. Thông báo cho tác giả REVIEW khi Fanpage tiếp quản Place (#103, PR #116 Draft) đang mở PR. Dashboard quản trị nâng cao (#102, `SE214-59`) đã merge PR #141 (`8b0ee98`) và hoàn thiện kiểm thử/hồ sơ nghiệm thu tại [`SE214-59-nghiem-thu.md`](SE214-59-nghiem-thu.md) (`P1 — Ngoài MVP P0 · PENDING PO APPROVAL`). Giao diện lưu bài viết (#104, `SE214-76`) đã merge vào `main` tại PR #122 (`526a196`, kèm ghi nhận nợ `TD-REACTION-01`), nhưng thuộc phạm vi mở rộng P1 và không nằm trong điều kiện nghiệm thu cốt lõi MVP P0.

## Lỗi đã biết

`⟨Liệt kê từ #90, #91, #92 các lỗi còn mở tại commit phát hành, kèm mức độ và cách tránh. Không phát hành nếu còn lỗi P0 về bảo mật hoặc toàn vẹn dữ liệu.⟩`

## Kiểm tra sau deploy

`⟨Bảng kết quả mục 4 của quy trình phát hành: người kiểm tra, thời điểm, Pass/Fail.⟩`

## Rollback

Theo mục 5 của [quy trình phát hành](SE214-55-phat-hanh-v1.0.md) và mục "Rollback native" của [SE214-28-CD.md](SE214-28-CD.md). Rollback target Backend (Azure): `⟨previous_revision từ state.json, hoặc "chưa có" nếu là lần deploy đầu⟩`. Rollback target Frontend (Cloudflare Workers): `⟨Worker version ID trước đó, hoặc "chưa có" nếu là lần deploy đầu⟩`. Rà soát migration mới bổ sung (Flyway / `infra/azure/`): `⟨không có thay đổi phá vỡ tương thích ngược / mô tả phương án xử lý dữ liệu⟩`.

## Xác nhận

PO: `⟨tên, thời điểm, link comment #96⟩` · Tech Lead: `⟨tên, thời điểm, link comment #96⟩`
