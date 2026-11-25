# SE214-70 — Điều phối Sprint Review & Tổng hợp Báo cáo Tiến độ

- **Jira:** [SE214-70](https://edison001002019.atlassian.net/browse/SE214-70) (`In Progress`)
- **GitHub Issue:** [#98](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/98) · Milestone `Sprint 3` · Nhãn `PM`
- **Điều phối (PM):** Tiến Sơn (`@Jandz01` / Jira `24521533`)
- **Reviewer:** Chính: Tú (`@NguyenAnhTuM10`) · Phụ: Thiên Sơn (`@BoyinGlasses`)
- **Đợt review:** Tổng kết **Sprint 2 (23–29/11/2026)** & Chuẩn bị bàn giao sang **Sprint 3 (30/11–07/12/2026)**
- **Trạng thái tài liệu:** **Bản chuẩn bị đã xác minh số liệu (25/11/2026) — Chờ PO (`@robinson1712`) & Tech Lead (`@NguyenAnhTuM10`) xác nhận kết quả nghiệm thu trong buổi Sprint Review.**
- **Phân biệt phạm vi:** Tài liệu này điều phối buổi Sprint Review và tổng hợp số liệu tiến độ (`SE214-70`), **không làm thay** kịch bản demo & slide nghiệm thu thuộc `SE214-53` ([#94](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/94), Trường Sơn / PO).

---

## 1. Bản build & Số liệu tiến độ đã xác minh (ngày 25/11/2026)

| Hạng mục | Giá trị đã xác minh | Bằng chứng trực tiếp |
| :--- | :--- | :--- |
| **Commit `origin/main` hiện hành** | `04e3b37` (`chore: resolve non-blocking tech debt items from PR reviews (#73)`) | [Commit `04e3b37`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/commit/04e3b37) |
| **CI/CD trên `origin/main`** | **PASS** (`Test and build native Next.js UI`, `Build and test 19 services + common-lib`, `Deploy Next.js production to Cloudflare Workers`); `Publish backend release` **SKIPPED** (chờ `STAGING_DEPLOY_ENABLED`) | Run [`45599838155`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45599838155) & [`45600636321`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45600636321) |
| **PR đang mở duy nhất** | [PR #77](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/pull/77) (`SE214-29`, head `2ef43b8`) — **PASS 3/3** check bắt buộc (`post-service` PostgreSQL 18.7 gồm 5/5 `G2GateAcceptancePostgresTest`, Next.js `326/326` unit & `11/11` nhóm Chrome E2E) | Run [`45602375287`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45602375287) |
| **Tiến độ tổng dự án (Jira)** | **38 / 68 Done (55,9%)** · **5 In Progress** · **25 To Do** *(không tính 10 Epic)* | Sprint 0: `11/11` · Sprint 1: `10/10` · Sprint 2: `17/19` · Sprint 3: `0/28` (`4 In Progress`) |
| **Tỷ lệ hoàn thành Sprint 2** | **17 / 19 issue Done (89,5%)** · **96 / 102 SP Done** *(còn `SE214-29` 3 SP chờ merge PR #77 & `SE214-30` 3 SP chờ chốt G2)* | Jira `project = SE214` + GitHub PR `#52`–`#77` |
| **Hạng mục hỗ trợ ngoài Jira Sprint 2 đã merge** | 3 PR bổ sung chất lượng: PR `#65` (`README.md`), PR `#73` (xử lý 7/13 nợ kỹ thuật từ PR `#14`–`#68`), PR `#76` (Spatial Bento UI + i18n VI/EN) | `e2f9370`, `04e3b37`, `6a5dccb` |

---

## 2. Chương trình điều phối Sprint 2 Review (dự kiến 45 phút)

- **Thành phần mời tham dự:**
  - **PO:** Nguyễn Hữu Trường Sơn (`@robinson1712`) — xác nhận nghiệp vụ & nghiệm thu AC/AT.
  - **Tech Lead / Reviewer chính:** Tú (`@NguyenAnhTuM10`) — xác nhận hợp đồng API, SHA bàn giao G2 (`#37`) & chốt độ ưu tiên kỹ thuật Sprint 3.
  - **PM / BA / QA (Điều phối):** Tiến Sơn (`@Jandz01`) — dẫn phiên, đối chiếu số liệu, ghi biên bản & action items.
  - **Developers / DevOps:** Minh Hoàng (`@MHoang26ct`), Thiên Sơn (`@BoyinGlasses`), Minh (`@BlueSilhouette26`).
- **Nội dung phiên làm việc:**
  1. *(5 phút)* Điểm lại số liệu Sprint 2 (`17/19` Done, `2` mục G2 đang chốt) và bản build `04e3b37` + PR `#77` (`2ef43b8`).
  2. *(20 phút)* Demo & đối chiếu AC/AT từng nhóm tính năng Sprint 2 (Mục 3) — chỉ rõ phần đã chạy CI/PostgreSQL thật vs phần chưa chạy trên staging/Maps key thật.
  3. *(10 phút)* PO/BA & TL cho quyết định nhận / chưa nhận, chốt 6 mục nợ kỹ thuật (`TECH_DEBT.md`) và nguyên tắc đóng băng P1 trong Sprint 3 (Mục 4).
  4. *(10 phút)* Chốt Action Items mở khóa G2 (`26–27/11`) và kế hoạch vào Sprint 3 (`30/11–07/12`) (Mục 5).

---

## 3. Danh sách tính năng demo Sprint 2 — Đối chiếu AC/AT & Bằng chứng

*(Quy ước trạng thái trung thực: **PASS (CI/Auto)** = đã pass trên PostgreSQL 18.7 / unit / headless Chrome fixture trong CI; **BLOCKED (Live/Staging)** = chưa chạy trực tiếp trên VM Azure staging hoặc thiếu Google Maps API key thật; **CHƯA ĐẠT / TO DO** = chưa triển khai.)*

| Jira / GH | Tính năng & Người phụ trách | PR / SHA | Tiêu chí SRS (AT) | Kết quả tầng Tự động / CI | Trạng thái trên Backend / Staging thật | Quyết định PO/BA *(điền khi họp)* |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `SE214-25` / `#33` | Admin duyệt/từ chối Proposal & xử lý bài chờ *(Hoàng)* | PR `#52` (`6dd1944`) | `AT-02`–`04`, `AT-22` | **PASS** (`ProposalDecisionPostgresTest` 22/22 + `docs/SE214-25-nghiem-thu.md`) | **Chưa chạy live staging** (VM tắt — `BLK-01`) | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-24` / `#34` | Trang chi tiết Place, ghim & nút Chỉ đường *(Thiên Sơn)* | PR `#55` (`c65ec7f`) | `AT-42`, `AT-43`, `AT-45`, `AT-46` | **PASS** (unit + Chrome E2E `test_connected_places` & `g2_gate`) | **BLOCKED (Live)** — chờ staging + **Google Maps API key thật** để kiểm ghim/fallback REVIEW thật | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-27` / `#35` | Form SHARE/REVIEW, PUBLIC/FRIENDS, nâng cấp 1 chiều *(Thiên Sơn)* | PR `#60` (`c0a8542`) | `AT-05`–`07`, `AT-30` | **PASS** (unit + 8 nhóm Chrome fixture) | **Chưa chạy live**; phần thuộc tính sâu còn chờ backend `#78` (`SE214-33`) | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-29` / `#36` | Kịch bản kiểm thử cổng G2: Place → Post *(Tiến Sơn)* | PR `#77` (`2ef43b8`, **OPEN**) | `AT-01`–`04`, `AT-22`, `AT-41`–`46` | **PASS** (CI `45602375287`: `5/5` `G2GateAcceptancePostgresTest`, `11/11` Chrome E2E; `3` ca `PostDiscardedMongoTest` **SKIPPED** do thiếu Mongo test URI) | **BLOCKED (Live)** — chờ duyệt merge PR `#77` + bật staging & Maps key cho 5 bước smoke cuối | `[ ] Nhận tầng auto / [ ] Chờ live` |
| `SE214-30` / `#37` | Review code & hợp nhất nhánh G2 *(Tú)* | Chưa có PR/biên bản | Cổng G2 | **CHƯA THỰC HIỆN (`To Do`)** | Chờ duyệt PR `#77`, ghi SHA & contract OpenAPI bàn giao sang G3 | `[ ] Đẩy hạn 27/11` |
| `SE214-31` / `#38` | Chấm điểm cộng đồng `P = 50% A + 50% C` & trọng số `log₂` *(Tú)* | PR `#63` (`c543e42`) | `AT-10`–`14`, `AT-24` | **PASS** (`ReviewRatingPostgresTest` trên PostgreSQL 18.7) | **Chưa chạy nghiệm thu đa actor G3** (`#81`); nợ `TD-POST-04` (`summaryVersion` khi xóa cứng) | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-32` / `#39` | Cooldown 30 ngày & tối đa 2 lượt sửa REVIEW *(Hoàng)* | PR `#53` (`0bb483f`) | `AT-14`–`22` | **PASS** (PostgreSQL CI) | **Chưa chạy nghiệm thu G3** (`#81`) & staging thật | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-35` / `#40` | Tìm Place theo tên/địa chỉ không phân biệt dấu *(Trường Sơn)* | PR `#58` (`2b9359e`) | `AT-38` | **PASS** (`PlaceSearchPostgresTest` 9/9 + `docs/SE214-35-nghiem-thu.md`) | **Chưa chạy live staging**; `TD-POST-02` hoãn chờ đo p95 | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-37` / `#41` | REVIEW `FRIENDS`: ẩn danh & chỉ đọc cho người ngoài *(Tú)* | PR `#74` (`0a2a30c`) | `AT-06`–`09` | **PASS** (`PostAudiencePostgresTest` trên PostgreSQL 18.7) | **Chưa chạy live staging** (đã gỡ phụ thuộc backend cho `#34`) | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-38` / `#42` | Kết bạn, theo dõi, chặn — ma trận riêng tư *(Thiên Sơn)* | PR `#64` (`ba78dcb`) | `AT-07`, `AT-08`, `AT-37` | **PASS** (unit + Chrome fixture) | **Chưa chạy live staging**; nợ `TD-FE-02` (hủy Follow 2 chiều khi Block ở BE) | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-39` / `#43` | Rate limiting Gateway & giám sát (`X-Trace-Id`) *(Minh / Hoàng)* | PR `#68` (`76e44f6`) + `#73` | NFR Gateway | **PASS** (CI + `docs/SE214-39-nghiem-thu.md`, đã xử lý `TD-GW-01..03`) | **Chưa chạy đo tải trên Azure thật** | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-41` / `#44` | Xác minh Fanpage theo chi nhánh & chặn leo thang *(Hoàng)* | PR `#54` (`5fe7502`) + `#73` | `AT-31`, `AT-32` | **PASS** (CI backend, đã bổ sung advisory lock `TD-FP-01`) | **Chưa có UI** (`#83`) & **chưa chạy nghiệm thu đa actor** (`#87`) | `[ ] Nhận BE / [ ] Chờ UI` |
| `SE214-60` / `#45` | Quy tắc Place tạm đóng / đóng vĩnh viễn *(Minh / Tiến Sơn)* | PR `#69` (`0b6bf16`) | `AT-23`, `AT-49` | **PASS** (PostgreSQL CI) | **Chưa chạy live staging** | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-62` / `#46` | Bảo vệ URL ảnh/video của bài `FRIENDS` *(Minh / Trường Sơn)* | PR `#67` (`e153b7b`) | `AT-30` | **PASS** (CI + `docs/SE214-62-nghiem-thu.md`) | **Chưa kiểm URL trực tiếp trên S3/staging thật** | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-63` / `#47` | Giới hạn 2 lượt sửa nội dung & media cho mỗi SHARE *(Tú)* | PR `#70` (`7cb62f9`) | `AT-47`, `TC-SH01`, `TC-SH02` | **PASS** (PostgreSQL CI) | **Chưa chạy live staging** | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-64` / `#48` | Thực thi Block xuyên module ở Backend *(Tú)* | PR `#61` (`563a2af`) | `AT-37` | **PASS** (CI backend) | **Chưa tích hợp Chat STOMP** (`#84`) & chưa kiểm live | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-65` / `#49` | Hồi quy Feed Follow & bộ đếm Reaction *(Trường Sơn)* | PR `#57` (`e353745`) | `AT-07`, `AT-08` | **PASS** (CI + `docs/SE214-65-nghiem-thu.md`) | **Chưa chạy live staging** | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-73` / `#50` | Hồ sơ cá nhân & ma trận truy cập 6 vai trò *(Thiên Sơn)* | PR `#66` (`297cc5d`) | `AT-07`, `AT-08` | **PASS** (unit + Chrome E2E 6 vai trò) | **Chưa chạy live staging** | `[ ] Nhận / [ ] Chưa nhận` |
| `SE214-74` / `#51` | Bình luận bài viết: tương tác & phân quyền *(Trường Sơn)* | PR `#56` (`f249763`) | `AT-06`, `AT-37` | **PASS** (CI + `docs/SE214-74-nghiem-thu.md`) | **Chưa chạy live staging** | `[ ] Nhận / [ ] Chưa nhận` |
| *(Ngoài Sprint 2)* `#75` | Nâng cấp giao diện Spatial Bento + i18n VI/EN *(Thiên Sơn)* | PR `#76` (`6a5dccb`) | UI/UX | **PASS** (Next.js CI `326/326` unit, `11/11` Chrome E2E, deploy Cloudflare Workers) | Đã lên bản Cloudflare Workers; chờ rà soát tiếp trong `SE214-51` (`#92`) | `[ ] Nhận / [ ] Ghi nhận` |

### Tóm tắt các phần CHƯA chạy được trên backend/môi trường thật (bắt buộc nêu rõ trong Review)

1. **Toàn bộ lượt smoke live G2 & Google Maps key thật:** Azure staging VM (`doan1-165c7def.centralindia.cloudapp.azure.com`) hiện tắt, cờ `STAGING_DEPLOY_ENABLED` chưa bật, và chưa có bản build với Google Maps API key thật → các ca live của `SE214-24` (`#34`) và `SE214-29` (`#36`) đang ở trạng thái **Blocked (Live)** dù tầng tự động đã PASS 100%.
2. **`PostDiscardedMongoTest` (3 ca ở `notification-service`):** Đang **SKIPPED** trên CI vì runner chưa cấu hình `NOTIFICATION_TEST_MONGO_URI`.
3. **Các nhóm AT thuộc Sprint 3 chưa triển khai code (tuyệt đối không ghi PASS):**
   - `AT-25`–`AT-29` (12 thuộc tính, Ưu/Nhược điểm, bộ lọc thuộc tính): chờ `#78`, `#79`, `#80`.
   - `AT-33`, `AT-34`, `AT-48` (Fanpage phản hồi REVIEW, quản lý Fanpage): `#82` đang `In Progress`, `#83` đang `To Do`.
   - `AT-35`, `AT-36` & live smoke Chat P0: chờ `#84`, `#85`, `#87` (**chưa bắt đầu**).
   - `AT-40` (xử lý báo cáo, gỡ bài & audit log Admin): chờ `#86`.
   - Thông báo cơ bản P0: chờ `#89` (`SE214-75`).

---

## 4. Tổng hợp phản hồi PO / BA & Quyết định Scope / Bug

*(Điền trực tiếp kết quả thống nhất trong buổi Sprint Review; mỗi quyết định lỗi hoặc đổi phạm vi đều gắn issue liên kết.)*

| Chủ đề cần PO / BA / TL chốt | Đề xuất của PM (căn cứ số liệu 25/11) | Issue liên kết | Quyết định chính thức *(PO/BA/TL điền)* |
| :--- | :--- | :--- | :--- |
| **1. Đóng cổng G2 (`#36`, `#37`)** | Duyệt & merge PR `#77` theo tầng tự động trước `27/11`; giữ rõ danh sách 5 bước smoke live khi staging + Maps key sẵn sàng. | [#36](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/36), [#37](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/37), [PR #77](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/pull/77) | `[ ] Đồng ý / [ ] Yêu cầu thêm: ...` |
| **2. Đóng băng 7 hạng mục P1 (`37 SP`) đầu Sprint 3** | Theo nguyên tắc `P0 trước P1` của `PB-58`, chỉ mở làm `#99`–`#105` sau khi G4 (`#88`) xong và PO duyệt, nhằm bảo vệ tải Thiên Sơn (`46 SP`) và Tú. | `#99`–`#105` | `[ ] Đồng ý / [ ] Ngoại lệ: ...` |
| **3. Phân bổ 6 mục nợ kỹ thuật còn mở (`TECH_DEBT.md`)** | Đưa `TD-POST-04`, `TD-POST-05`, `TD-FE-02` vào `#91` (`SE214-50`); đưa `TD-FE-01` vào `#92` (`SE214-51`); giữ hoãn `TD-POST-02` (đo p95) và `TD-AUTH-01` (giữ contract 429). | `#91`, `#92` | `[ ] Đồng ý / [ ] Chỉnh lại: ...` |
| **4. Mốc G5 & Release (`07/12` vs `15/12`)** | Xác nhận lịch nộp/demo cuối cùng để điều phối `#90`, `#93`, `#94`, `#95`, `#96` (hiện Jira đặt chung hạn `07/12`). | `#90`, `#93`–`#96` | `[ ] Chốt ngày demo: ...` |
| **5. Phản hồi phát sinh khác của PO/BA** | *(Ghi nhận trong buổi họp — mọi lỗi mới hoặc thay đổi phạm vi phải mở GitHub Issue + Jira tương ứng.)* | *(Mở mới nếu có)* | `...` |

**Xác nhận nghiệm thu sau buổi Review:**
- **Product Owner (`@robinson1712` — Trường Sơn):** `[ ] Chưa xác nhận` · Ngày: `___/___/2026`
- **Tech Lead (`@NguyenAnhTuM10` — Tú):** `[ ] Chưa xác nhận` · Ngày: `___/___/2026`
- **PM / BA (`@Jandz01` — Tiến Sơn):** Đã tổng hợp số liệu xác minh ngày `25/11/2026`.

---

## 5. Kế hoạch xử lý đầu việc chưa đạt & Danh sách Action Items

| # | Action Item cụ thể | Issue liên quan | Người phụ trách | Thời hạn | Điều kiện hoàn thành |
| :-: | :--- | :--- | :--- | :---: | :--- |
| 1 | Review chốt & Squash Merge [PR #77](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/pull/77) (`SE214-29`, head `2ef43b8`, CI xanh 3/3) | `#36` (`SE214-29`) | Thiên Sơn (`@BoyinGlasses`) & Tú (`@NguyenAnhTuM10`) | `26/11/2026` | PR `#77` merge vào `main` qua `merge_pr.py`. |
| 2 | Chốt biên bản review & hợp nhất nhánh G2 (ghi commit SHA & bản OpenAPI thống nhất cho G3) | `#37` (`SE214-30`) | Tú (`@NguyenAnhTuM10`) | `27/11/2026` | Đóng `#37` / Jira `SE214-30` → Done. |
| 3 | Chốt phương án bật lại Azure staging (hoặc môi trường tích hợp) + Google Maps API key thật để chạy 5 bước smoke live G2 & `#34` | `#36`, `#34`, `#93` | Minh (`@BlueSilhouette26`) & Tú (`@NguyenAnhTuM10`) | `27/11/2026` | Có URL/bản build chạy thật + log kết quả 5 bước smoke. |
| 4 | Đóng gọn Sprint 2 và kích hoạt Sprint 3 trên Jira board | `#97` (`SE214-69`) | Tiến Sơn (`@Jandz01`) & Trường Sơn (`@robinson1712`) | `29/11/2026` | Sprint 6 `closed`, Sprint 7 `active` đúng ngày `30/11`. |
| 5 | Khởi động ngay 4 đầu việc P0 không bị phụ thuộc đầu Sprint 3: `#78` (12 thuộc tính), `#84` (Chat STOMP), `#82`/`#86` (Fanpage reply & Moderation), `#89` (Notification P0) | `#78`, `#84`, `#82`, `#86`, `#89` | Tú (`#78, #84`), Hoàng (`#82, #86`), Trường Sơn (`#89`) | `30/11–02/12` | Mở PR có CI xanh để giải phóng dây chuyền FE (`#79, #80, #83, #85`) & QA (`#81, #87`). |
| 6 | Triển khai sớm phần không bị chặn: `#80` (lọc danh mục/điểm/tiện ích) và nửa đầu `#81` (nghiệm thu Rating/Cooldown/Privacy đã có trên `main`) | `#80`, `#81`, `#92` | Thiên Sơn (`#80, #92`), Tiến Sơn (`#81`) | `30/11/2026` | Giảm dồn việc giai đoạn `02–05/12`. |
| 7 | Tổ chức kiểm thử live smoke Chat P0 ngay khi `#84` có bản chạy backend thật | `#84`, `#85`, `#87` | Tú & Tiến Sơn | `03/12/2026` | Log pass `AT-35`–`AT-37` trên backend thật (điều kiện cổng G4/G5). |
| 8 | Cập nhật định kỳ sổ blocker/rủi ro (`SE214-69`) & tổ chức Sprint 3 Review chốt phát hành v1.0 (`SE214-70`) | `#97`, `#98` | Tiến Sơn (`@Jandz01`) | `03/12` & `07/12` | Biên bản cuối có xác nhận PO/BA/TL và đủ bằng chứng SHA/CI. |
