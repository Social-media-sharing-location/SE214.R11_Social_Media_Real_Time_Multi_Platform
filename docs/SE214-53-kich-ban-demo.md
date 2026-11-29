# SE214-53 / GitHub #94 — Kịch bản demo và slide nghiệm thu

- Jira: [SE214-53](https://edison001002019.atlassian.net/browse/SE214-53) · Issue: [#94](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/94)
- Người phụ trách: Trường Sơn (PO, `@robinson1712`). Reviewer chính: Tú (`@NguyenAnhTuM10`); phụ: Thiên Sơn (`@BoyinGlasses`), Tiến Sơn (`@Jandz01`).
- Phụ thuộc: kiểm thử hồi quy [#90](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/90), môi trường production Azure [#93](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/93).
- Slide: [SE214-53-slide-nghiem-thu.md](SE214-53-slide-nghiem-thu.md).
- Trạng thái: **bản cập nhật ngày 29/11/2026 theo `origin/main` (`33a7e7f`)**. Bảng trạng thái ở mục 2 phải được đối chiếu lại một lần nữa vào ngày T-1 (xem checklist mục 7); chỉ được trình bày "chạy được" những dòng đã kiểm chứng trên môi trường demo.

## 1. Nguyên tắc trình bày

1. Chỉ demo chức năng đã merge vào `main`, có bằng chứng kiểm thử, và chạy được trên môi trường demo ngày hôm đó. Chức năng còn ở PR mở hoặc chưa làm thì nói rõ là **chưa có**, không mô phỏng.
2. Mỗi bước demo nêu rõ tầng bằng chứng: **Live** (chạy trên môi trường thật trong buổi), **Auto** (chỉ có kiểm thử tự động/CI), **Chưa có**.
3. Chat chỉ demo khi smoke live đạt (AC của issue). Nếu không, chuyển sang slide giới hạn.
4. Không đưa dữ liệu thật của người dùng vào demo; chỉ dùng tài khoản và dữ liệu seed ở mục 4.

## 2. Trạng thái chức năng tại `main` (`33a7e7f`, 28/11/2026)

| Luồng | P | Trạng thái | Tầng | Bằng chứng |
|---|---|---|---|---|
| Đăng ký / đăng nhập / quên mật khẩu OTP | P0 | Đã merge | Auto | PR #21, #23 (`docs/SE214-20-nghiem-thu.md`) |
| Tìm Place theo tên/địa chỉ không dấu & bộ lọc Phase 1 (`q`, `categoryId`, `minRating`) | P0 | Đã merge (Phase 1); Phase 2 lọc `attributeIds`/`amenityIds` đang mở **PR #135** | Auto | `docs/SE214-35-nghiem-thu.md`, PR #125 (#80) |
| Đề xuất Place có ảnh + ghim Google Maps | P0 | Đã merge (UI `/proposals` đang chờ **PR #140** gỡ gate preview) | Auto | PR #22, #32 |
| Admin duyệt/từ chối đề xuất, xử lý bài chờ | P0 | Đã merge | Auto | `docs/SE214-25-nghiem-thu.md`, `docs/SE214-29-nghiem-thu.md` |
| Trang Place, ghim, nút Chỉ đường | P0 | Đã merge | Auto (Maps key thật chưa kiểm live) | PR #55, `docs/SE214-29-nghiem-thu.md` |
| SHARE/REVIEW, Công khai/Bạn bè, nâng quyền 1 chiều | P0 | Đã merge | Auto | PR #60, #74 |
| Chấm điểm cộng đồng P = 50% A + 50% C, điểm Place log₂ | P0 | Đã merge (BE + UI) | Auto | PR #63, #108, `docs/SE214-40-nghiem-thu.md` |
| Cooldown REVIEW 30 ngày, SHARE/REVIEW tối đa 2 lượt sửa | P0 | Đã merge | Auto | PR #53, #70, `docs/SE214-40-nghiem-thu.md` |
| 12 thuộc tính chuyên sâu & hiển thị Ưu–Nhược điểm kèm `n` | P0 | **Đã merge (BE + UI)** | Auto | PR #128 (#78), PR #124 (#79), `docs/SE214-40-nghiem-thu.md` |
| REVIEW Bạn bè ẩn danh, chỉ đọc với người ngoài | P0 | Đã merge | Auto | PR #74, `docs/SE214-40-nghiem-thu.md` |
| Kết bạn, theo dõi, Block xuyên module | P0 | Đã merge | Auto | PR #61, #64, `docs/SE214-40-nghiem-thu.md` |
| Bảo vệ ảnh/video bài Bạn bè qua URL | P0 | Đã merge | Auto (MinIO thật chờ live) | `docs/SE214-62-nghiem-thu.md`, `docs/SE214-40-nghiem-thu.md` |
| Bình luận, Reaction, Feed Follow | P0 | Đã merge | Auto | `docs/SE214-65-nghiem-thu.md`, `docs/SE214-74-nghiem-thu.md` |
| Thông báo theo quyền & chống trùng giao lại sự kiện | P0 | **Đã merge** | Auto (6 ca MongoDB thật chờ live) | PR #113 (#89), `docs/SE214-75-nghiem-thu.md` |
| Place tạm đóng / đóng vĩnh viễn | P0 | Đã merge | Auto | PR #69, `docs/SE214-40-nghiem-thu.md` |
| Xác minh Fanpage, phản hồi REVIEW & hồ sơ tự khai báo | P0 | **Backend đã merge** (xác minh + phản hồi REVIEW + vai trò + hồ sơ tự khai báo); UI Phase 1 đã merge, **UI Phase 2 đang mở PR #136** | Auto | PR #54, #109, PR #131 (#82), `docs/SE214-47-nghiem-thu.md` |
| Báo cáo vi phạm, khóa tài khoản, nhật ký quản trị | P0 | **Đã merge** | Auto | PR #129 (#86) (`ModerationAuditPostgresTest`, `AccountAdminPostgresTest`) |
| Chat và hộp yêu cầu tin nhắn (Stranger / Fanpage) | P0 | **Backend đã merge** (PR #130, #133); **UI Chat đang mở PR #134** (#85); chưa có smoke live trên MongoDB/backend thật | Chỉ demo khi smoke live đạt (`NFR-12`) | PR #130 (#84), PR #133 (#87), `docs/SE214-47-nghiem-thu.md` |
| Kiểm thử hồi quy G5 (#90) & Môi trường production Azure (#93) | P0 | **PR đang mở** (#138, #137); chưa chạy E2E live trên VM Azure | Chưa chạy live | #90 (PR #138), #93 (PR #137) |
| Gộp Place trùng (#99), tranh chấp Fanpage (#100), bài quảng bá (#101), bộ lọc giá và khu vực (#105) | P1 | **Chưa có** | Chỉ nêu trong slide giới hạn | #99–#101, #105 |
| Dashboard quản trị nâng cao (#102) & thông báo tiếp quản Place (#103) | P1 | **PR mở** (#141, #116 Draft) | Ngoài phạm vi demo P0 | #102, #103 |
| Giao diện lưu bài viết (#104) | P1 | **Đã merge** (PR #122 `526a196`) | Ngoài phạm vi nghiệm thu MVP P0 (nêu gọn ở slide giới hạn) | #104, PR #122 |

## 3. Môi trường demo

| Mức | Môi trường | Khi nào dùng | Điều kiện sẵn sàng |
|---|---|---|---|
| A (chính) | Production/staging Azure + frontend Cloudflare Workers | Khi #93 đã deploy, smoke lại 5 luồng chính đạt ở T-1 | Health check nội bộ toàn bộ service trên VM đạt; Maps key đã giới hạn referrer theo domain production; **đã gỡ cờ preview `NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW` cho `/proposals` và `/proposals/admin` (thuộc #92/#93)** để không trả 404 trên UI Cloudflare Workers (nếu chưa gỡ, Bước 3–4 chuyển sang dự phòng qua API/Swagger); tài khoản seed đã tạo |
| B (dự phòng) | Stack native trên máy trình chiếu (`infra/no-docker/scripts/Start.ps1`, dữ liệu cloud demo của nhóm) | Môi trường A lỗi trước hoặc trong buổi | `Doctor.ps1` đạt; `.runtime/env.ps1` và `frontend-web/.env.local` đã cấu hình (nếu #92 chưa gỡ gate preview trên `main` thì phải bật `NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW=1` khi chạy Mức B, hoặc dùng dự phòng API/Swagger cho Bước 3–4; lưu ý preview ảnh đề xuất trên `/proposals/admin` trả 404 nếu `#91`/`#92` chưa cấp ACL đọc `proposal_images` cho Admin); đã khởi động và chạy thử luồng 1–3 ngay trước buổi |
| C (dự phòng cuối) | Video quay sẵn luồng 1–8 trên A hoặc B, cộng fixture kết nối frontend (`frontend-web/tests/CONNECTED_FIXTURE.md`) | Cả A và B lỗi | Video đã kiểm tra phát được offline; khi dùng fixture phải nói rõ đây là dữ liệu fixture, **không** phải backend thật |

Phương án theo lỗi cụ thể:

- **UI `/proposals` hoặc `/proposals/admin` trả 404** (do chưa gỡ gate `NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW` thuộc #92/#93 trên bản build production): thực hiện Bước 3 (An tạo đề xuất Place + SHARE chờ) và Bước 4 (Admin duyệt) qua API/Swagger hoặc REST client đã chuẩn bị sẵn, sau đó mở trang Place mới trên web để tiếp tục Bước 5–6 với dữ liệu thật.
- **Google Maps lỗi** (key, billing, mạng): trang Place vẫn hiện tên, địa chỉ, tọa độ đã lưu và REVIEW; bộ chọn ghim có thông báo lỗi và nút thử lại, giữ giá trị đã chọn. Bước đề xuất Place chuyển sang dùng đề xuất seed đã có ghim (P-02 ở mục 4) và mở slide ảnh chụp bộ chọn ghim.
- **Chat lỗi hoặc chưa có smoke live đạt**: bỏ bước Chat, nói rõ trong slide giới hạn.
- **Một service backend lỗi giữa buổi**: chuyển sang môi trường B nếu đã khởi động sẵn; nếu không, chuyển sang video của bước đó.
- **Mất mạng**: video (mức C).

## 4. Dữ liệu seed

Tạo qua UI/API trên môi trường demo trước buổi (T-1). Không dùng email thật của thành viên; dùng hộp thư demo của nhóm. Mật khẩu chỉ lưu trong kênh nội bộ của nhóm, không ghi vào repo. **Lưu ý luật cooldown:** hệ thống giới hạn mỗi cặp `(tác giả, Place)` tối đa 1 REVIEW trong 30 ngày (`review_creation_ledger`, áp dụng chung cho Công khai và Bạn bè) — không seed quá 1 REVIEW của cùng tác giả trên cùng một Place.

| Mã | Dữ liệu | Mục đích |
|---|---|---|
| U-ADMIN | Tài khoản Admin (tạo bằng `ADMIN_BOOTSTRAP_TOKEN` một lần, sau đó xóa token khỏi cấu hình) | Duyệt đề xuất, duyệt xác minh Fanpage |
| U-AN | Người dùng An | Tác giả chính: đề xuất Place, SHARE/REVIEW |
| U-BINH | Người dùng Bình, **bạn bè** của An | Xem REVIEW Bạn bè đầy đủ, chấm điểm cộng đồng |
| U-CHI | Người dùng Chi, chỉ **theo dõi** An | Thấy REVIEW Bạn bè ở dạng ẩn danh, chỉ đọc |
| U-DUNG | Người dùng Dũng, đã **Block** An | Không thấy nội dung của An |
| U-OWNER | Chủ Fanpage "Cà phê Góc Sân" | Gửi xác minh Fanpage, xem Fanpage Hub |
| PL-01 | Place có sẵn "Cà phê Góc Sân" (danh mục cafe), có tọa độ | Trang Place (Bước 5), REVIEW Bạn bè (Bước 8), Fanpage (Bước 10) |
| PL-02 | Place thứ hai để tìm kiếm không dấu ("Bun cha" ↔ "Bún chả"), **chưa có REVIEW của An** | Tìm kiếm (Bước 2); Place dự phòng cho Bước 6 nếu không tạo Place mới ở Bước 3–4 |
| P-01 | Tại `PL-01`: **1 REVIEW Bạn bè của An (`U-AN`) bắt buộc đính kèm ít nhất 1 ảnh** (lưu sẵn URL ảnh từ phiên `U-AN`/`U-BINH` để kiểm thử AT-37 ở Bước 8) và **2 REVIEW Công khai do Bình (`U-BINH`) và Chi (`U-CHI`) đăng** (mỗi tác giả 1 REVIEW để không chạm `409 REVIEW_COOLDOWN`), kèm 2–3 lượt chấm điểm cộng đồng chéo | Điểm Place ban đầu (Bước 5), kiểm tra quyền riêng tư, ẩn danh & bảo vệ URL ảnh (Bước 8) |
| P-02 | 1 đề xuất Place của An đang chờ, có ảnh và ghim, kèm 1 SHARE chờ | Dự phòng cho bước đề xuất khi Maps lỗi |
| F-01 | Fanpage "Cà phê Góc Sân" của U-OWNER, đơn xác minh PL-01 đang chờ | Bước Fanpage |

## 5. Kịch bản (khoảng 25 phút)

| # | Bước | Người trình bày (đề xuất) | Thao tác | Kết quả cần thấy | AC/AT |
|---|---|---|---|---|---|
| 0 | Mở đầu | Trường Sơn | Slide 1–3: bài toán, phạm vi P0, vai trò thành viên | — | — |
| 1 | Đăng nhập | Thiên Sơn | Đăng nhập live tài khoản An trên cửa sổ 1; xác nhận các cửa sổ/profile độc lập đã đăng nhập sẵn cho Bình (cửa sổ 2), Chi (cửa sổ 3), Dũng (`U-DUNG`, cửa sổ 4), Admin (`U-ADMIN`, cửa sổ 5) và chủ Fanpage (`U-OWNER`, cửa sổ 6) | Sáu phiên độc lập sẵn sàng cho Bước 4–10 mà không phải đăng nhập tay `U-DUNG`, `U-ADMIN` hay `U-OWNER` giữa buổi | FR đăng nhập |
| 2 | Tìm Place | Trường Sơn | Tìm "bun cha" | Ra PL-02 dù gõ không dấu | AT-38 |
| 3 | Đề xuất Place + ghim Maps | Trường Sơn | An tạo đề xuất Place mới (`PL-NEW`) có ảnh, chọn ghim trên `/proposals`, đăng 1 SHARE chờ *(yêu cầu đã gỡ gate `NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW` thuộc #92/#93; dự phòng: gọi API/Swagger)* | Đề xuất ở trạng thái chờ; SHARE chưa hiện công khai | AT-01, AT-41 |
| 4 | Admin duyệt | Hoàng | U-ADMIN duyệt đề xuất trên `/proposals/admin` *(dự phòng: gọi API/Swagger; lưu ý: trên `main` hiện tại `MediaService` chưa cấp ACL đọc `proposal_images` cho Admin nên nếu `#91`/`#92` chưa bổ sung trước T-1 thì thao tác duyệt vẫn thành công nhưng preview ảnh đề xuất trên `/proposals/admin` sẽ trả 404 kèm thông báo không tải được ảnh)* | Place mới `PL-NEW` có trang, SHARE chờ được đăng | AT-02–04, AT-22 |
| 5 | Trang Place, chỉ đường | Thiên Sơn | Mở PL-01: ghim, nút Chỉ đường, danh sách bài (`P-01` gồm REVIEW Công khai của Bình/Chi và điểm Place ban đầu) | Bản đồ đúng tọa độ; nếu Maps lỗi thì hiện địa chỉ + tọa độ | AT-42–46 |
| 6 | SHARE / REVIEW | Thiên Sơn | An đăng 1 REVIEW Công khai tại **Place mới `PL-NEW` vừa duyệt ở Bước 4** (hoặc tại `PL-02` nếu Bước 3–4 dùng dự phòng chưa tạo Place mới — tránh `PL-01` nơi An đã có REVIEW seed để không chạm cooldown 30 ngày), rồi sửa nội dung 1 lần | Đăng thành công (không bị `409 REVIEW_COOLDOWN`); hiển thị số lượt sửa còn lại (còn 1/2 lượt) | AT-05, AT-47 |
| 7 | Rating 50/50 | Tú | Bình chấm điểm cộng đồng cho REVIEW Công khai An vừa đăng ở Bước 6 | Điểm REVIEW (P = 50% A + 50% C) và điểm Place cập nhật theo công thức log₂ | AT-10–14 |
| 8 | Privacy | Tú | Mở REVIEW Bạn bè đã seed (có ảnh đính kèm) của An tại `PL-01` (`P-01`) lần lượt trên cửa sổ của Bình, Chi và Dũng (`U-DUNG`), rồi mở trực tiếp URL ảnh bài Bạn bè (lấy từ phiên `U-AN`/`U-BINH`) trên cửa sổ Chi và Dũng | Bình thấy đủ (gồm ảnh); Chi thấy ẩn danh chỉ đọc; Dũng không thấy; mở trực tiếp URL ảnh bài Bạn bè bằng Chi/Dũng nhận 404 | AT-06–09, AT-30, AT-37 |
| 9 | Thuộc tính & Ưu/Nhược điểm | Tú | Trên `REVIEW` Công khai An tạo ở Bước 6 (hoặc lần sửa đầu tiên trong 2 lượt sửa), mở mục đánh giá chuyên sâu (mặc định đóng, mở ra 1 thuộc tính gợi ý của danh mục Café theo `D-04`), chấm điểm 1–2 thuộc tính (ví dụ *Chất lượng đồ uống*, *Không gian yên tĩnh*), lưu rồi mở thẻ **Ưu/Nhược điểm** trên trang Place và nhấn nút `+` mở rộng *(bộ lọc theo thuộc tính/tiện ích chỉ demo thêm nếu PR `#135` của `#80` Phase 2 đã merge trước T-1)* | Đáp ứng AC1 (`SE214-53`) và tiêu chí `(c)` SRS §1.1.6: mục chuyên sâu đóng mặc định, không tự điền 3; thống kê Ưu/Nhược (`>50%`) cập nhật `n` và điểm trung bình; bấm `+` hiện đủ 2 nhóm Ưu/Nhược, ẩn thuộc tính 50%/chưa phân loại | AT-25–29, TC-N03 |
| 10 | Fanpage | Hoàng | U-ADMIN duyệt đơn xác minh F-01 trên hàng đợi duyệt; U-OWNER mở Fanpage Hub (PR #109) kiểm tra trạng thái xác minh 1:1 và vai trò quản trị, đồng thời đăng phản hồi chính thức của Fanpage lên `REVIEW` trên `PL-01` *(backend `#82` đã merge tại PR `#131`; dùng trực tiếp UI nếu PR `#136` của `#83` Phase 2 đã merge trước T-1, hoặc gọi API `POST /api/reviews/{id}/fanpage-reply` dự phòng)* | Fanpage thành chính thức của PL-01; một Place không có 2 Fanpage chính thức; phản hồi hiển thị đúng quyền (Friend thấy đủ, outsider thấy ẩn danh không lộ `authorId`) và Fanpage không sửa/xóa được REVIEW của User | AT-31–34, AT-48 |
| 11 | Thông báo & Kiểm duyệt | Trường Sơn | An kiểm tra thông báo duyệt đề xuất/bài chờ (`#89` PR #113 đã merge); nếu còn thời gian, trình bày thêm luồng Admin xử lý báo cáo vi phạm & nhật ký audit (`#86` PR #129 đã merge) | Thông báo đúng người nhận, không lộ danh tính tác giả `REVIEW FRIENDS` với outsider; hành động kiểm duyệt có bản ghi audit | FR-03, FR-06, AT-40, TC-N02 |
| 12 | Chat (P0 có điều kiện) | Minh | Chỉ demo nếu UI `#85` (PR `#134`) đã merge và smoke live chat đạt ở T-1 (`NFR-12`): người lạ/Fanpage gửi yêu cầu chat → An chấp nhận → nhắn tin realtime 2 chiều | Chặn nhắn trực tiếp trước khi chấp nhận; sau Accept gửi/nhận tin nhắn realtime 2 chiều qua WebSocket STOMP | AT-35, AT-36 |
| 13 | Kiểm thử và hạ tầng | Tiến Sơn, Minh | Slide kết quả CI/kiểm thử hồi quy (#90), kiến trúc triển khai (#93) | Số liệu lấy từ run CI của commit được tag | — |
| 14 | Giới hạn và kế hoạch | Trường Sơn | Slide giới hạn P0/P1 | — | — |

Phân công người trình bày ở trên là **đề xuất** theo vai trò trong dự án; PO và TL xác nhận trong buổi họp chuẩn bị (mục 7). Mỗi bước có một người dự phòng là người viết code của bước đó.

## 6. Vai trò thành viên

| Thành viên | Vai trò dự án | Phần trình bày đề xuất |
|---|---|---|
| Trường Sơn (`@robinson1712`) | PO | Mở đầu, tìm/đề xuất Place, thông báo, giới hạn |
| Tú (`@NguyenAnhTuM10`) | Tech Lead / Scrum Master | Chấm điểm, quyền riêng tư, kiến trúc |
| Hoàng (`@MHoang26ct`) | Developer | Duyệt đề xuất, Fanpage |
| Thiên Sơn (`@BoyinGlasses`) | Developer (Frontend) | Đăng nhập, trang Place, SHARE/REVIEW |
| Minh (`@BlueSilhouette26`) | DevOps | Triển khai, Chat (nếu đạt) |
| Tiến Sơn (`@Jandz01`) | PM / BA / QA | Kết quả kiểm thử, điều phối thời gian |

## 7. Checklist chuẩn bị

**T-3 (04/12/2026)**

- [ ] Đối chiếu lại bảng mục 2 với `main`: issue/PR nào đã merge, bằng chứng nào mới.
- [ ] Chốt môi trường A (#93) hoặc quyết định dùng B làm chính.
- [ ] Kiểm tra trạng thái gỡ cờ preview `NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW` cho `/proposals` và `/proposals/admin` (#92/#93) và kiểm tra xem `#91`/`#92` đã bổ sung ACL đọc `proposal_images` cho Admin trên `/proposals/admin` chưa; nếu chưa gỡ gate trên production, chuẩn bị sẵn request API/Swagger dự phòng cho Bước 3–4 (và bật biến môi trường trên Mức B nếu chạy Mức B).
- [ ] Họp 15 phút xác nhận người trình bày và người dự phòng.

**T-1 (06/12/2026)**

- [ ] Tạo dữ liệu seed mục 4 trên môi trường dùng thật (tuân thủ giới hạn 1 REVIEW/tác giả/Place trong 30 ngày); chạy thử toàn bộ kịch bản một lần, bấm giờ.
- [ ] Smoke live Chat; ghi kết quả. Không đạt thì xóa bước 12 khỏi slide demo.
- [ ] Quay video luồng 1–8 (mức C).
- [ ] Cập nhật số liệu slide 9 theo run CI của commit sẽ gắn tag v1.0 (#96).

**Ngày demo**

- [ ] Health check môi trường 30 phút trước; khởi động sẵn môi trường B.
- [ ] Mở sẵn 6 cửa sổ/profile trình duyệt độc lập: 1 cửa sổ sẵn sàng để đăng nhập live tài khoản An (`U-AN`) ở Bước 1, và 5 cửa sổ đã đăng nhập sẵn cho Bình (`U-BINH`), Chi (`U-CHI`), Dũng (`U-DUNG`), Admin (`U-ADMIN`) và chủ Fanpage (`U-OWNER` cho Bước 10).
- [ ] Tắt thông báo hệ điều hành, đóng ứng dụng có dữ liệu cá nhân.
