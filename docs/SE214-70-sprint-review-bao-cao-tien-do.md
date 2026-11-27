# SE214-70 — Điều phối Sprint Review & Tổng hợp Báo cáo Tiến độ

- **Jira:** [SE214-70](https://edison001002019.atlassian.net/browse/SE214-70) (`In Progress`)
- **GitHub Issue:** [#98](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/98) · Milestone `Sprint 3` · Nhãn `PM`
- **Điều phối (PM):** Tiến Sơn (`@Jandz01` / Jira `24521533`)
- **Reviewer:** Chính: Tú (`@NguyenAnhTuM10`) · Phụ: Thiên Sơn (`@BoyinGlasses`)
- **Đợt review:** Tổng kết **Sprint 2 (23–29/11/2026)** & Theo dõi chuyển tiếp sang **Sprint 3 (30/11–07/12/2026)**
- **Trạng thái tài liệu:** **Bản đồng bộ số liệu chốt G2 (`27/11/2026`) — Chờ PO (`@robinson1712`) & Tech Lead (`@NguyenAnhTuM10`) xác nhận kết quả nghiệm thu trong buổi Sprint Review.**
- **Phân biệt phạm vi:** Tài liệu này điều phối buổi Sprint Review và tổng hợp số liệu tiến độ (`SE214-70`), **không làm thay** kịch bản demo & slide nghiệm thu thuộc `SE214-53` ([#94](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/94), Trường Sơn / PO).

---

## 1. Bản build & Số liệu tiến độ đã xác minh (ngày 27/11/2026)

| Hạng mục | Giá trị đã xác minh | Bằng chứng trực tiếp |
| :--- | :--- | :--- |
| **Commit `origin/main` hiện hành** | `c03a327` (`feat(notification): thông báo theo quyền tại thời điểm xem, chống trùng khi giao lại sự kiện (SE214-75) (#113)`) | [Commit `c03a327`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/commit/c03a327) |
| **CI/CD trên `origin/main` (`c03a327`)** | **PASS**: `Test and build native Next.js UI` (`419/419` unit, `14/14` nhóm Chrome E2E), `Build and test` (**965 PASS / 7 skipped** trên PostgreSQL 18.7: `common-lib` `16/16`, `api-gateway` `47/47`, `auth-service` `71/71`, `user-service` `96/96`, `post-service` **383/383 PASS / 0 skipped**, `comment-service` `53/53`, `reaction-service` `40/40`, `fanpage-service` `82/82`, `chat-service` `36/36`, `feed-service` `31/31`, `moderation-service` `17/17`, `notification-service` **41 PASS / 6 skipped**, `media-service` **52 PASS / 1 skipped**), `Deploy Next.js production to Cloudflare Workers` **PASS**; `Publish backend release` **SKIPPED** (chờ `STAGING_DEPLOY_ENABLED`) | Run [`45973603107`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45973603107) & [`45973633268`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45973633268) |
| **Tình trạng cổng G2 & Sprint 2** | **Hoàn tất 19 / 19 issue Done (100%) · 102 / 102 SP Done** — `#36` (`SE214-29`, PR `#77` `9f553ba` & PR `#121` `fdbe220`) đóng ngày `26/11`; `#37` (`SE214-30`, PR `#110` `4acc97f`) đóng ngày `27/11`. *(Phần 5 bước smoke live trên VM staging + Google Maps key thật vẫn ghi nhận `BLOCKED (Live)` để chạy bù cùng hạ tầng `#93`.)* | Jira `sprint = 6` + PR `#52`–`#77`, `#110`, `#121` |
| **Tiến độ tổng dự án (Jira)** | **41 / 68 Done (60,3%)** · **14 In Progress (20,6%)** · **13 To Do (19,1%)** *(không tính 10 Epic)* | Sprint 0: `11/11` · Sprint 1: `10/10` · Sprint 2: `19/19` · Sprint 3: `1/28` (`14 In Progress`, `13 To Do`) |
| **Tiến độ sớm Sprint 3 đã vào `main`** | **1 issue Done:** `SE214-75` (`#89` — PR `#113` `c03a327`). **Đã merge Phase 1 / một phần (giữ mở issue):** `SE214-36` (`#80` Phase 1 — PR `#125` `35eec64`), `SE214-43` (`#83` Phase 1 — PR `#109` `246e136`), `SE214-51` (`#92` — PR `#108` `6bfd999` & PR `#123` `970d2c5` đóng `TD-FE-01`), `SE214-69` (`#97` — PR `#106` `c88c9b3`), `SE214-70` (`#98` — PR `#107` `385d3e3`) | `c03a327`, `970d2c5`, `35eec64`, `246e136`, `6bfd999`, `c88c9b3`, `385d3e3` |
| **Hạng mục hỗ trợ & PR đang mở trên GitHub** | **Hỗ trợ đã merge:** PR `#65` (`README.md`), PR `#73` (6/13 nợ kỹ thuật; cộng `TD-POST-03` ở PR `#22` và `TD-FE-01` ở PR `#123` là **8/13 mục đã đóng**), PR `#76` (Spatial Bento UI + i18n VI/EN), PR `#112` (dọn tài liệu tạm). **4 PR backend P0 đang review/xử lý review:** `#128` (`SE214-33` / `#78`, `92eb2d5`, CI 3/3 xanh), `#129` (`SE214-46` / `#86`, `43d7e26`, đã sửa 5 mục review), `#130` (`SE214-44` / `#84`, `e7054fa`, chờ sửa review), `#131` (`SE214-42` / `#82`, `08a2e7a`, chờ sửa review). **5 PR đang giữ chờ `HOLD_BLOCKED`:** `#124` (`SE214-34`), `#119` (`SE214-53`), `#120` (`SE214-55`), `#122` (`SE214-76`), `#116` Draft (`SE214-66`) | `e2f9370`, `04e3b37`, `6a5dccb`, `ff31859`, `970d2c5`; PR `#116, #119, #120, #122, #124, #128–#131` |

---

## 2. Chương trình điều phối Sprint 2 Review (dự kiến 45 phút)

- **Thành phần mời tham dự:**
  - **PO:** Nguyễn Hữu Trường Sơn (`@robinson1712`) — xác nhận nghiệp vụ & nghiệm thu AC/AT.
  - **Tech Lead / Reviewer chính:** Tú (`@NguyenAnhTuM10`) — xác nhận hợp đồng API, bàn giao G2 (`#37`) & chốt kế hoạch hợp nhất 4 PR backend P0 (`#128`–`#131`) của Sprint 3.
  - **PM / BA / QA (Điều phối):** Tiến Sơn (`@Jandz01`) — dẫn phiên, đối chiếu số liệu, ghi biên bản & action items.
  - **Developers / DevOps:** Minh Hoàng (`@MHoang26ct`), Thiên Sơn (`@BoyinGlasses`), Minh (`@BlueSilhouette26`).
- **Nội dung phiên làm việc:**
  1. *(5 phút)* Điểm lại kết quả chốt Sprint 2 (**19/19 Done — 100%**, `102/102 SP`), tiến độ sớm Sprint 3 (`1/28 Done`, `14 In Progress`, đã mở đủ 4 PR backend P0 `#128`–`#131`) và CI xanh trên `c03a327` (`45973603107`).
  2. *(20 phút)* Demo & đối chiếu AC/AT từng nhóm tính năng Sprint 2 + các phần Sprint 3 đã vào `main` (Mục 3) — chỉ rõ phần đã chạy CI/PostgreSQL 18.7 thật vs phần chưa chạy trên staging/Maps key thật.
  3. *(10 phút)* PO/BA & TL cho quyết định nhận / chưa nhận, chốt 2 điểm mở Privacy của PR `#74`, 5 mục nợ kỹ thuật còn mở (`TECH_DEBT.md`) và nguyên tắc giữ chặn P1 (`#116`, `#122`, `#99`–`#105`) đến khi xong G4 (`#88`) (Mục 4).
  4. *(10 phút)* Chốt Action Items hoàn tất review/merge `#128`–`#131` để mở khóa FE/QA G3 & G4 trong Sprint 3 (`30/11–07/12`) (Mục 5).

---

## 3. Danh sách tính năng demo Sprint 2 & tiến độ sớm Sprint 3 — Đối chiếu AC/AT & Bằng chứng

*(Quy ước trạng thái trung thực: **PASS (CI/Auto)** = đã pass trên PostgreSQL 18.7 / unit / headless Chrome fixture trong CI tại baseline `origin/main` `c03a327`, run [`45973603107`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45973603107); **BLOCKED (Live/Staging)** = chưa chạy trực tiếp trên VM Azure staging hoặc thiếu Google Maps API key thật; **CHƯA THỰC HIỆN** = chưa triển khai.)*

| Jira / GH | Tính năng & Người phụ trách | PR / SHA | Tiêu chí SRS (AT) | Kết quả tầng Tự động / CI (baseline `c03a327`) | Trạng thái trên Backend / Staging thật | Quyết định PO/BA *(điền khi họp)* |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `SE214-25` / `#33` | Admin duyệt/từ chối Proposal & xử lý bài chờ *(Hoàng)* | PR `#52` (`6dd1944`) | `AT-02`–`04`, `AT-22` | **PASS** (`ProposalDecisionPostgresTest` **32/32** trên `c03a327` + `docs/SE214-25-nghiem-thu.md`) | **Chưa chạy live staging** (VM tắt — `BLK-01`) | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-24` / `#34` | Trang chi tiết Place, ghim & nút Chỉ đường *(Thiên Sơn)* | PR `#55` (`c65ec7f`) | `AT-42`, `AT-43`, `AT-45`, `AT-46` | **PASS** (`test:unit` + Chrome E2E `test_connected_places` & `test_connected_g2_gate`) | **BLOCKED (Live)** — chờ staging + **Google Maps API key thật** để kiểm ghim/fallback REVIEW thật | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-27` / `#35` | Form SHARE/REVIEW, PUBLIC/FRIENDS, nâng cấp 1 chiều *(Thiên Sơn)* | PR `#60` (`c0a8542`) | `AT-05`–`07`, `AT-30` | **PASS** (`test:unit` + `test_connected_share_review` trong `14/14` nhóm Chrome E2E) | **Chưa chạy live**; phần thuộc tính sâu chờ merge PR `#128` (`#78` / `SE214-33`) | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-29` / `#36` | Kịch bản kiểm thử cổng G2: Place → Post *(Tiến Sơn)* | PR `#77` (`9f553ba`) & PR `#121` (`fdbe220`, **CLOSED `26/11`**) | `AT-01`–`04`, `AT-22`, `AT-41`–`46` | **PASS** (CI `45973603107`: `5/5` `G2GateAcceptancePostgresTest`, `14/14` Chrome E2E, `docs/SE214-29-nghiem-thu.md`; `PostDiscardedMongoTest` `3` ca **SKIPPED** do thiếu Mongo test URI) | **BLOCKED (Live)** — tầng tự động hoàn tất; 5 bước smoke live chuyển theo dõi sang đợt bật staging/`#93` | `[ ] Nhận tầng auto / [ ] Chờ live` |
| `SE214-30` / `#37` | Review code & hợp nhất nhánh G2 *(Tú)* | PR `#110` (`4acc97f`, **CLOSED `27/11`**) | Cổng G2 | **PASS** (`docs/SE214-30-bien-ban-review-g2.md`, bàn giao commit SHA & hợp đồng OpenAPI cho G3) | Đã chốt biên bản G2; smoke live trên staging vẫn theo dõi ở `BLK-01` / `#93` | `[ ] Nhận / [ ] Ghi nhận` |
| `SE214-31` / `#38` | Chấm điểm cộng đồng `P = 50% A + 50% C` & trọng số `log₂` *(Tú)* | PR `#63` (`c543e42`) + UI PR `#108` (`6bfd999`) | `AT-10`–`14`, `AT-24` | **PASS** (`ReviewRatingPostgresTest` **2/2** trên PostgreSQL 18.7 + `test_connected_sprint2_wiring`) | **Chưa chạy nghiệm thu đa actor G3** (`#81`); nợ `TD-POST-04` (`summaryVersion` khi xóa cứng) | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-32` / `#39` | Cooldown 30 ngày & tối đa 2 lượt sửa REVIEW *(Hoàng)* | PR `#53` (`0bb483f`) + UI PR `#108` (`6bfd999`) | `AT-14`–`22` | **PASS** (PostgreSQL 18.7 CI + `test_connected_sprint2_wiring`) | **Chưa chạy nghiệm thu G3** (`#81`) & staging thật | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-35` / `#40` | Tìm Place theo tên/địa chỉ không phân biệt dấu *(Trường Sơn)* | PR `#58` (`2b9359e`) | `AT-38` | **PASS** (`PlaceSearchPostgresTest` **26/26** trên `c03a327` sau PR `#125` + `docs/SE214-35-nghiem-thu.md`) | **Chưa chạy live staging**; `TD-POST-02` hoãn chờ đo p95 | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-37` / `#41` | REVIEW `FRIENDS`: ẩn danh & chỉ đọc cho người ngoài; nâng cấp quyền hiển thị 1 chiều *(Tú)* | PR `#74` (`0a2a30c`) | `AT-06`–`09`, **`AT-30`** | **PASS** (`PostAudiencePostgresTest` **1/1** + unit tests trên PostgreSQL 18.7) | **Chưa chạy live staging** (đã gỡ phụ thuộc backend cho cả **`#34` và `#35`**). Còn **2 điểm mở từ PR `#74`** cần chốt: (i) `media-service` chưa nhận ngữ cảnh Fanpage; (ii) cần BA xác nhận vai trò Fanpage (`OWNER`/`ADMIN`/`EDITOR`) được xem danh tính tác giả | `[ ] Nhận / [ ] Chờ chốt 2 điểm mở` |
| `SE214-38` / `#42` | Kết bạn, theo dõi, chặn — ma trận riêng tư *(Thiên Sơn)* | PR `#64` (`ba78dcb`) | `AT-07`, `AT-08`, `AT-37` | **PASS** (`test:unit` + `test_connected_social_privacy`) | **Chưa chạy live staging**; nợ `TD-FE-02` (hủy Follow 2 chiều khi Block ở BE) | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-39` / `#43` | Rate limiting Gateway & giám sát (`X-Trace-Id`) *(Minh / Hoàng)* | PR `#68` (`76e44f6`) + `#73` | NFR Gateway | **PASS** (`api-gateway` **47/47** + `docs/SE214-39-nghiem-thu.md`, đã xử lý `TD-GW-01..03`) | **Chưa chạy đo tải trên Azure thật** | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-41` / `#44` | Xác minh Fanpage theo chi nhánh & chặn leo thang *(Hoàng)* | PR `#54` (`5fe7502`) + `#73` + UI Phase 1 `#109` (`246e136`) | `AT-31`, `AT-32` | **PASS** (`fanpage-service` **82/82**, đã có `TD-FP-01` & `test_connected_fanpage`) | Đã có UI xác minh & phân quyền Phase 1 (`#83`); **chưa chạy nghiệm thu đa actor** (`#87`) và chờ merge PR `#131` (`#82`) cho phản hồi REVIEW | `[ ] Nhận BE+UI P1 / [ ] Chờ #131` |
| `SE214-60` / `#45` | Quy tắc Place tạm đóng / đóng vĩnh viễn *(Minh / Tiến Sơn)* | PR `#69` (`0b6bf16`) + UI PR `#108` (`6bfd999`) | `AT-23`, `AT-49` | **PASS** (`PlaceClosureRulesTest` **15/15** + PostgreSQL 18.7 CI + `test_connected_sprint2_wiring`) | **Chưa chạy live staging** | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-62` / `#46` | Bảo vệ URL ảnh/video của bài `FRIENDS` *(Minh / Trường Sơn)* | PR `#67` (`e153b7b`) | `AT-30` | **PASS** (CI + `docs/SE214-62-nghiem-thu.md`; `LegacyPostMediaMigrationMinioTest` `1` ca **SKIPPED** trong `media-service` `52 PASS / 1 skipped` do thiếu `MEDIA_TEST_MINIO_URL`) | **Chưa kiểm URL trực tiếp trên S3/staging thật** | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-63` / `#47` | Giới hạn 2 lượt sửa nội dung & media cho mỗi SHARE *(Tú)* | PR `#70` (`7cb62f9`) + UI PR `#108` (`6bfd999`) | `AT-47`, `TC-SH01`, `TC-SH02` | **PASS** (`ShareEditLimitTest` **37/37** + PostgreSQL 18.7 CI + `test_connected_sprint2_wiring`) | **Chưa chạy live staging** | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-64` / `#48` | Thực thi Block xuyên module ở Backend *(Tú)* | PR `#61` (`563a2af`) | `AT-37` | **PASS** (CI backend) | **Chưa tích hợp Chat STOMP** (chờ merge PR `#130` / `#84`) & chưa kiểm live | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-65` / `#49` | Hồi quy Feed Follow & bộ đếm Reaction *(Trường Sơn)* | PR `#57` (`e353745`) | `AT-07`, `AT-08` | **PASS** (`feed-service` **31/31**, `reaction-service` **40/40** + `docs/SE214-65-nghiem-thu.md`) | **Chưa chạy live staging** | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-73` / `#50` | Hồ sơ cá nhân & ma trận truy cập 6 vai trò *(Thiên Sơn)* | PR `#66` (`297cc5d`) | `AT-07`, `AT-08` | **PASS** (`test:unit` + `test_connected_profile_access` 6 vai trò) | **Chưa chạy live staging** | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-74` / `#51` | Bình luận bài viết: tương tác & phân quyền *(Trường Sơn)* | PR `#56` (`f249763`) | `AT-06`, `AT-37` | **PASS** (`comment-service` **53/53** + `docs/SE214-74-nghiem-thu.md`) | **Chưa chạy live staging** | `[ ] Nhận / [ ] Chưa nhận` |
| *(Sprint 3 — Done)* `SE214-75` / `#89` | Thông báo cơ bản: danh sách, kiểm quyền tại thời điểm xem & chống trùng *(Trường Sơn)* | PR `#113` (`c03a327`, **CLOSED `27/11`**) | Notification P0 | **PASS** (`notification-service` **41 PASS / 6 skipped** + `docs/SE214-75-nghiem-thu.md` + `419/419` FE unit; `PostDiscardedMongoTest` `3` ca & `NotificationOwnershipMongoTest` `3` ca **SKIPPED** trên CI do thiếu `NOTIFICATION_TEST_MONGO_URI`) | **Chưa chạy live staging** (đã verify MongoDB/PostgreSQL thật ở local theo tác giả báo trong `SE214-75-nghiem-thu.md`) | `[ ] Nhận / [ ] Chưa nhận` |
| *(Sprint 3 — Phase 1)* `SE214-36` / `#80`, `SE214-43` / `#83`, `SE214-51` / `#92` & `#75` | Bộ lọc Place Phase 1 (`q, categoryId, minRating`), Fanpage Hub Phase 1, Spatial Bento + i18n VI/EN & nối UI Sprint 2/3 (`TD-FE-01`) *(Thiên Sơn)* | PR `#76` (`6a5dccb`), `#108` (`6bfd999`), `#109` (`246e136`), `#125` (`35eec64`), `#123` (`970d2c5`) | `AT-31, 32, 38` & UI/UX | **PASS** (CI `45973603107`: `419/419` unit, `14/14` nhóm Chrome E2E, `PlaceSearchPostgresTest` **26/26**, Deploy Cloudflare Workers **PASS**) | Đã lên bản Cloudflare Workers; giữ mở `#80` (chờ `#128, #131`), `#83` (chờ `#131`), `#92` (chờ staging/G5) | `[ ] Ghi nhận Phase 1` |

### Tóm tắt các phần CHƯA chạy được trên backend/môi trường thật (bắt buộc nêu rõ trong Review)

1. **Toàn bộ lượt smoke live G2 & Google Maps key thật:** Azure staging VM (`doan1-165c7def.centralindia.cloudapp.azure.com`) vẫn tắt, cờ `STAGING_DEPLOY_ENABLED` chưa bật, và chưa có bản build với Google Maps API key thật → 5 bước smoke live của `SE214-24` (`#34`) và `SE214-29` (`#36`) vẫn ở trạng thái **Blocked (Live)** dù tầng tự động đã hoàn tất và PASS 100%.
2. **3 lớp kiểm thử tích hợp bị SKIPPED trên CI (`45973603107`) do thiếu hạ tầng phụ trợ:** `PostDiscardedMongoTest` (`3` ca) và `NotificationOwnershipMongoTest` (`3` ca) ở `notification-service` (`41 PASS / 6 skipped`, thiếu `NOTIFICATION_TEST_MONGO_URI`), và `LegacyPostMediaMigrationMinioTest` (`1` ca) ở `media-service` (`52 PASS / 1 skipped`, thiếu `MEDIA_TEST_MINIO_URL`).
3. **Các nhóm AT thuộc Sprint 3 chưa hợp nhất vào `main` (tuyệt đối không ghi PASS trên `main`):**
   - `AT-25`–`AT-29` (12 thuộc tính, Ưu/Nhược điểm, bộ lọc thuộc tính): `#78` (`SE214-33`) đã mở **PR `#128`** (`92eb2d5`, đã sửa góp ý review & CI 3/3 xanh, chờ re-review/merge); FE đã có PR `#124` (`#79`, `HOLD_BLOCKED`) và Phase 1 `#80` (`PR #125`).
   - `AT-33`, `AT-34`, `AT-48` (Fanpage phản hồi REVIEW & chỉnh sửa tự khai báo): `#82` (`SE214-42`) đã mở **PR `#131`** (`08a2e7a`, đang chờ sửa góp ý review); FE đã xong Phase 1 `#83` (`PR #109`).
   - `AT-35`, `AT-36` & live smoke Chat P0: `#84` (`SE214-44`) đã mở **PR `#130`** (`e7054fa`, đang chờ sửa góp ý review); UI `#85` & live smoke `#87` chưa bắt đầu.
   - `AT-40` (xử lý báo cáo, khóa tài khoản & audit log Admin): `#86` (`SE214-46`) đã mở **PR `#129`** (`43d7e26`, đã sửa 5 mục review, chờ CI & re-review/merge).

---

## 4. Tổng hợp phản hồi PO / BA & Quyết định Scope / Bug

*(Điền trực tiếp kết quả thống nhất trong buổi Sprint Review; mỗi quyết định lỗi hoặc đổi phạm vi đều gắn issue liên kết.)*

| Chủ đề cần PO / BA / TL chốt | Đề xuất của PM (căn cứ số liệu 27/11) | Issue liên kết | Quyết định chính thức *(PO/BA/TL điền)* |
| :--- | :--- | :--- | :--- |
| **1. Xác nhận chốt cổng G2 (`#36`, `#37`) & kế hoạch chạy bù smoke live** | Cả `#36` (`SE214-29`, PR `#77`/`#121`) và `#37` (`SE214-30`, PR `#110`) đã hoàn tất & đóng tầng tự động/biên bản (Sprint 2 đạt `19/19 Done`). Xác nhận chuyển 5 bước smoke live + Google Maps key thật sang chạy bù cùng mốc dựng môi trường `#93` (`BLK-01`). | [#36](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/36), [#37](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/37), [#93](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/93) | `[ ] Đồng ý / [ ] Yêu cầu thêm: ...` |
| **2. Chốt 2 điểm mở Privacy của PR `#74` (`SE214-37`)** | (i) BA chốt vai trò Fanpage (`OWNER`/`ADMIN`/`EDITOR` hay chỉ `OWNER`/`ADMIN`) được xem danh tính tác giả `REVIEW FRIENDS` (`AT-09`); (ii) Mở issue/gắn follow-up vào `#91` (`SE214-50`) để `media-service` nhận ngữ cảnh Fanpage cho phép tải ảnh/video riêng tư của `REVIEW FRIENDS` (`AT-30`). | `#88`, `#91` *(hoặc mở issue `media-service` mới)* | `[ ] Chốt vai trò: ... / [ ] Gắn follow-up: ...` |
| **3. Giữ đóng băng 7 hạng mục P1 (`37 SP`) đến sau G4** | Tiếp tục giữ `HOLD_BLOCKED` cho PR `#122` (`SE214-76`) & PR `#116` Draft (`SE214-66`) và không mở thêm `#99`–`#102`, `#105` cho đến khi G4 (`#88`) xanh và PO duyệt, ưu tiên hợp nhất xong 4 PR backend P0 (`#128`–`#131`). | `#99`–`#105`, PR `#116`, `#122` | `[ ] Đồng ý / [ ] Ngoại lệ: ...` |
| **4. Phân bổ 5 mục nợ kỹ thuật còn mở (`TECH_DEBT.md`)** | Đã hoàn tất `TD-FE-01` ở PR `#123` (`970d2c5`, tổng **8/13 đã đóng**). Đưa `TD-POST-04`, `TD-POST-05`, `TD-FE-02` vào `#91` (`SE214-50`); giữ hoãn `TD-POST-02` (đo p95) và `TD-AUTH-01` (giữ contract 429). | `#91`, `#90` | `[ ] Đồng ý / [ ] Chỉnh lại: ...` |
| **5. Mốc G5 & Release (`07/12` vs `15/12`)** | Xác nhận lịch nộp/demo cuối cùng để điều phối `#90`, `#93`, `#94` (PR `#119`), `#95`, `#96` (PR `#120`) (hiện Jira đặt chung hạn `07/12`). | `#90`, `#93`–`#96` | `[ ] Chốt ngày demo: ...` |
| **6. Phản hồi phát sinh khác của PO/BA** | *(Ghi nhận trong buổi họp — mọi lỗi mới hoặc thay đổi phạm vi phải mở GitHub Issue + Jira tương ứng.)* | *(Mở mới nếu có)* | `...` |

**Xác nhận nghiệm thu sau buổi Review:**
- **Product Owner (`@robinson1712` — Trường Sơn):** `[ ] Chưa xác nhận` · Ngày: `___/___/2026`
- **Tech Lead (`@NguyenAnhTuM10` — Tú):** `[ ] Chưa xác nhận` · Ngày: `___/___/2026`
- **PM / BA (`@Jandz01` — Tiến Sơn):** Đã đồng bộ số liệu xác minh ngày `27/11/2026` (baseline `c03a327`, CI run `45973603107`).

---

## 5. Kế hoạch xử lý đầu việc chưa đạt & Danh sách Action Items

*(Cập nhật tiến độ ngày `27/11/2026`: Action Item #1 (`#37` / `SE214-30`), Notification P0 (`#89` / `SE214-75`) và Phase 1 của `#80`, `#83`, `#92` đã vào `main` tại `c03a327`; toàn bộ 4 đầu việc backend P0 gốc `#78, #82, #84, #86` đều đã có PR `#128`–`#131`.)*

| # | Action Item cụ thể | Issue liên quan | Người phụ trách | Thời hạn | Trạng thái (`27/11`) & Điều kiện hoàn thành |
| :-: | :--- | :--- | :--- | :---: | :--- |
| 1 | Chốt biên bản review & hợp nhất nhánh G2 (ghi commit SHA & bản OpenAPI thống nhất cho G3) | `#37` (`SE214-30`) | Tú (`@NguyenAnhTuM10`) | `27/11/2026` | **Đã hoàn tất (`27/11`)** — PR `#110` (`4acc97f`) merged, `#37` đóng `COMPLETED`, Jira `SE214-30` → `Done`. |
| 2 | Chốt phương án bật lại Azure staging / dựng môi trường `#93` + Google Maps API key thật để chạy bù 5 bước smoke live G2 & `#34` | `#36`, `#34`, `#93` | Minh (`@BlueSilhouette26`) & Tú (`@NguyenAnhTuM10`) | `30/11/2026` | **Đang mở (`BLK-01`)** — cần URL/bản build chạy thật + log kết quả 5 bước smoke. |
| 3 | Chốt 2 điểm mở Privacy của PR `#74` (vai trò Fanpage xem tác giả `REVIEW FRIENDS` & kế hoạch follow-up `media-service`) | `#98`, `#88`, `#91` | Trường Sơn (`@robinson1712`), Tiến Sơn (`@Jandz01`), Tú (`@NguyenAnhTuM10`) | `29/11/2026` | **Đang mở** — ghi quyết định vào Mục 4 và mở/gắn issue liên kết. |
| 4 | Đóng gọn Sprint 2 (`19/19 Done`) và kích hoạt Sprint 3 trên Jira board | `#97` (`SE214-69`) | Tiến Sơn (`@Jandz01`) & Trường Sơn (`@robinson1712`) | `29/11/2026` | **Đang mở (`BLK-04`)** — Sprint 6 `closed`, Sprint 7 `active` đúng ngày `30/11`. |
| 5 | Hoàn tất xử lý review, re-review & merge **4 PR backend P0 gốc** đã mở: `#128` (`#78` — đã sửa review & CI 3/3 xanh), `#129` (`#86` — đã sửa 5 mục review), `#130` (`#84` — sửa 4 điểm chặn + OpenAPI), `#131` (`#82` — sửa 3 điểm chặn & đồng bộ `ForbiddenException`/CORS với `#130`) *(riêng `#89` Notification P0 đã Done tại PR `#113` `c03a327`)* | `#78` (`#128`), `#86` (`#129`), `#84` (`#130`), `#82` (`#131`) | Tiến Sơn (`@Jandz01`), Tú (`@NguyenAnhTuM10`), Thiên Sơn (`@BoyinGlasses`) | `28–30/11/2026` | **Đang xử lý review (4/4 đã có PR)** — merge CI xanh 3/3 vào `main` để mở khóa `#124`, `#80` P2, `#83` P2, `#85`, `#81`, `#87`. |
| 6 | Nối live FE Phase 2 & chạy nghiệm thu G3 (`#81`) ngay khi `#128` & `#131` lên `main` *(Phase 1 `#80` PR `#125`, Phase 1 `#83` PR `#109`, UI `#92` PR `#108`/`#123` và bản chuẩn bị `#79` PR `#124` đã xong)* | `#79`, `#80`, `#81`, `#83` | Thiên Sơn (`#79, #80, #83`), Tiến Sơn (`#81`) | `01–03/12/2026` | **Chờ merge `#128` & `#131`** — mở khóa merge `#124`, hoàn tất Phase 2 `#80`/`#83` và biên bản nghiệm thu `#81`. |
| 7 | Tổ chức kiểm thử live smoke Chat P0 ngay khi `#130` (`#84`) merge và có bản chạy backend thật | `#84`, `#85`, `#87` | Tú & Tiến Sơn | `03/12/2026` | **Chờ merge `#130`** — log pass `AT-35`–`AT-37` trên backend thật (điều kiện cổng G4/G5). |
| 8 | Cập nhật định kỳ sổ blocker/rủi ro (`SE214-69`) & tổ chức Sprint 3 Review chốt phát hành v1.0 (`SE214-70`) | `#97`, `#98` | Tiến Sơn (`@Jandz01`) | `30/11`, `03/12` & `07/12` | **Đang vận hành** — biên bản cuối có xác nhận PO/BA/TL và đủ bằng chứng SHA/CI. |
