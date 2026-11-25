# SE214-69 — Theo dõi tiến độ, Blocker và Rủi ro SE214

- **Jira:** [SE214-69](https://edison001002019.atlassian.net/browse/SE214-69) (`In Progress`)
- **GitHub Issue:** [#97](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/97) · Milestone `Sprint 3` · Nhãn `PM`
- **Phụ trách (PM):** Tiến Sơn (`@Jandz01` / Jira `24521533`)
- **Reviewer:** Chính: Tú (`@NguyenAnhTuM10`) · Phụ: Thiên Sơn (`@BoyinGlasses`)
- **Ngày chốt số liệu:** `25/11/2026` (giờ Việt Nam) · **Mốc kiểm tra lại gần nhất:** `27/11/2026` (chốt G2) và `30/11/2026` (khởi động Sprint 3)
- **Baseline đối chiếu:**
  - `origin/main` SHA [`9f553ba`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/commit/9f553ba) *(đã gồm [PR #77](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/pull/77) `SE214-29`, squash merge lúc `19:08` ngày `25/11/2026`; GitHub `#36` giữ mở theo `Refs #36` chờ smoke live)*.
  - CI/CD trên `origin/main` (`9f553ba`): run [`45610988559`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45610988559) (**PASS**: Next.js UI `326/326` unit & `11/11` nhóm Chrome E2E, Build & test 19 services + common-lib trên PostgreSQL 18.7 với `post-service` **379/379 PASS / 0 skipped**, `notification-service` **34 PASS / 3 skipped** và `media-service` **52 PASS / 1 skipped**, Deploy Cloudflare Workers **PASS**); `Publish backend release` [`45611933688`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45611933688) (**SKIPPED** do chưa bật `STAGING_DEPLOY_ENABLED`).
  - Kế hoạch gốc đã duyệt: [PB-58_Sprint_Plan.docx](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/blob/main/docs/sprint-0/PB-58_Sprint_Plan.docx) (`SE214-68`, ngày `15/11/2026`), [PB-01_Kien_truc_D06.md](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/blob/main/docs/sprint-0/PB-01_Kien_truc_D06.md), [TECH_DEBT.md](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/blob/main/docs/TECH_DEBT.md).

---

## 1. Bảng tổng hợp tiến độ theo từng Sprint (xác minh Jira & GitHub ngày 25/11/2026)

Tổng phạm vi Jira SE214 (không tính 10 Epic gom nhóm): **68 đầu việc** = **38 Done (55,9%) · 5 In Progress (7,4%) · 25 To Do (36,8%)**.
Trên GitHub: **30 issue đang mở** (`#36`, `#37` chốt Sprint 2/G2 + `#78`–`#105` của Sprint 3).

| Sprint / Đợt điều phối | Thời gian kế hoạch | Tổng số | Done | In Progress | To Do | Trạng thái Jira Sprint | Blocker / Rủi ro trọng tâm | Người xử lý chính |
| :--- | :--- | :---: | :---: | :---: | :---: | :--- | :--- | :--- |
| **Sprint 0 / G1 + PM/BA nền** | 05–15/11/2026 | 11 | **11** | 0 | 0 | `closed` (hoàn tất 16/11) | Không còn blocker. Lưu ý: 11 issue này (`SE214-11,12,14–18,67,68,71,72`) vẫn hiển thị kèm trong truy vấn `sprint = 6` trên Jira, đã tách riêng để không đếm trùng. | Toàn nhóm |
| **Sprint 1** | 16–22/11/2026 | 10 | **10** | 0 | 0 | `closed` (đúng hạn 22/11) | Không còn blocker code (đã tách `SE214-78` CI ra khỏi `SE214-28`). Phần bật CD staging thực tế của `SE214-28` vẫn đang giữ cờ tắt chờ TL duyệt (`BLK-01`). | Minh, Hoàng, Tú, Thiên Sơn, Tiến Sơn |
| **Sprint 2** | 23–29/11/2026 | 19 | **17** | **1** (`SE214-29`) | **1** (`SE214-30`) | `future` *(chưa bấm Start Sprint trên Jira dù đã xong 17/19)* | `BLK-01`: VM Azure staging tắt + thiếu Google Maps API key thật chặn smoke live G2 (`#36`) & `#34`. `BLK-02`: PR `#77` (`SE214-29`) đã merge (`9f553ba`), còn chờ chốt biên bản `#37` (`SE214-30`). | Tú (`@NguyenAnhTuM10`), Minh (`@BlueSilhouette26`), Tiến Sơn (`@Jandz01`) |
| **Sprint 3** | 30/11–07/12/2026 | 28 *(21 P0/PM + 7 P1)* | **0** | **4** (`SE214-42,51,69,70`) | **24** | `future` (bắt đầu 30/11) | `BLK-03`: Chưa khởi động backend 12 thuộc tính `#78` và Chat STOMP `#84` (cổng P0 bắt buộc). `RSK-01/02`: Quá tải tập trung ở Thiên Sơn (`46 SP / 9 task`) và Tú (`4 task Sprint 3 + #37 G2`, reviewer chính `24/28` PR Sprint 3). | Tú, Thiên Sơn, Hoàng, Trường Sơn, Minh, Tiến Sơn |
| **Tổng cộng** | **05/11–07/12/2026** | **68** | **38** | **5** | **25** | — | — | — |

> **Xác nhận phân công:** 3 đầu việc từng ở trạng thái *"Chưa gán"* trong `PB-58` (`15/11/2026`) đều đã có Assignee đầy đủ trên cả Jira và GitHub: `SE214-49` (`#90`) → Tiến Sơn, `SE214-55` (`#96`) → Trường Sơn, `SE214-66` (`#103`) → Trường Sơn.

---

## 2. Báo cáo lệch lịch so với kế hoạch đã duyệt (`PB-58`)

So sánh lịch thực tế ngày `25/11/2026` với hai trục kế hoạch trong [PB-58_Sprint_Plan.docx](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/blob/main/docs/sprint-0/PB-58_Sprint_Plan.docx):

| Mốc / Gate | Lịch kế hoạch (`PB-58`) | Trạng thái thực tế (`25/11/2026`) | Độ lệch | Đánh giá & hành động |
| :--- | :--- | :--- | :--- | :--- |
| **G0 — Baseline** | 31/10–04/11 | Hoàn thành (`docs/sprint-0/SE214-14..16`) | Đã đóng | Đạt baseline backend thật & Next.js. |
| **G1 — D-06, OpenAPI, Schema** | 05/11–10/11 | Hoàn thành Sprint 0 ngày `16/11`, Migration `SE214-13` merge `20/11` (PR `#15` `febbfdf`) | +6 đến +10 ngày | Đã bù tiến độ hoàn toàn ở Sprint 1–2. |
| **G2 — Place → Proposal → Post E2E** | SRS: 11–20/11 · Sprint 2: 23–29/11 | 17/17 issue tính năng và PR `#77` (`SE214-29`, kiểm thử tự động G2) đã merge vào `main` (`9f553ba`); còn `#37` (`SE214-30`) chưa chốt và **thiếu smoke live staging + Maps key** (`BLK-01`) | Trễ +5 ngày so với mốc SRS; **đúng hạn Sprint 2 (`26–27/11`)** | Tú chốt `#37` (`SE214-30`) trước `27/11`; bật lại staging/Maps key để chạy 5 bước smoke live cuối cho `#36` & `#34`. |
| **G3 — Rating, Attributes, Search, Privacy** | SRS: 18–29/11 · Sprint 3: 30/11–03/12 | **Đã merge sớm:** Rating (`#38`), Cooldown (`#39`), Search (`#40`), Privacy FRIENDS (`#41`), Social/Block (`#42, #48`), Media (`#46`). **Chưa làm:** 12 thuộc tính (`#78`), Ưu/Nhược (`#79`), Bộ lọc (`#80`), Nghiệm thu G3 (`#81`). | Dự kiến lệch **+4 ngày** so với mốc SRS `29/11` (hạn Sprint 3 là `03/12`) | Khởi động `#78` ngay từ `26–27/11` (không chờ tới `30/11`) để mở khóa `#79`, `#80`, `#81`. |
| **G4 — Fanpage & Chat P0** | 26/11–06/12 | `SE214-41` (xác minh Fanpage) đã Done (PR `#54`); `SE214-42` (`#82`) đã `In Progress` (Hoàng); **Chat STOMP (`#84`, `#85`), Moderation (`#86`) và Notification (`#89`) chưa bắt đầu (`To Do`)**. | Đúng lịch khởi động, **nguy cơ trễ cao ở nhánh Chat P0** | Bắt buộc khởi động `#84` trước `30/11` để kịp live smoke `#87` trước `03/12`. |
| **G5 & Release v1.0** | `PB-58`: G5 `07–12/12`, REL `13–15/12` · Jira Sprint 3: hạn chung `07/12` | Chưa bắt đầu (riêng `#92` / `SE214-51` đang `In Progress` cùng UI redesign PR `#76`). | **Lệch nén lịch trên Jira** (dồn G5 + REL cùng hạn `07/12`) | Ưu tiên tuyệt đối P0; **đóng băng P1** (`#99`–`#105`, `37 SP`) cho đến khi G4 (`#88`) xanh và PO duyệt. |

---

## 3. Rà soát bắt buộc 5 mảng Blocker P0 theo SRS v1.4

*(Nguyên tắc: không đánh dấu hoàn thành khi thiếu bằng chứng chạy thật / CI xanh.)*

| Mảng P0 | Trạng thái hiện tại & Bằng chứng đã xác minh | Khoảng trống / Blocker còn mở | Tác động & Hướng xử lý |
| :--- | :--- | :--- | :--- |
| **1. Privacy & Access Control** | Đã merge: `SE214-37` (PR `#74` `0a2a30c`), `SE214-38` (PR `#64` `ba78dcb`), `SE214-62` (PR `#67` `e153b7b`), `SE214-64` (PR `#61` `563a2af`), `SE214-73` (PR `#66` `297cc5d`), `SE214-74` (PR `#56` `f249763`), `SE214-65` (PR `#57` `e353745`). CI `origin/main` `9f553ba` xanh (`45610988559`). | 1) **2 điểm mở được PR `#74` (`SE214-37`, mục *"Chưa làm trong PR này"*) ghi nhận liên quan `AT-09`/`AT-30`:** (i) `media-service` chưa nhận ngữ cảnh Fanpage nên Official Fanpage của Place thấy được tác giả `REVIEW FRIENDS` nhưng **chưa tải được ảnh/video riêng tư** của bài đó; (ii) `post-service` hiện dùng quyền `can-post` (`OWNER`, `ADMIN`, `EDITOR`) để xem danh tính tác giả `REVIEW FRIENDS`, SRS chưa chốt rõ vai trò Fanpage nào được xem (cần BA xác nhận).<br>2) **2 nợ kỹ thuật:** `TD-FE-02` (hủy Follow 2 chiều nguyên tử khi Block ở `user-service`) và `TD-POST-05` (đủ trường typed ở API danh sách bài).<br>3) Chưa có review bảo mật tổng thể G4 (`#88` / `SE214-48`) và kiểm thử quyền Notification (`#89` / `SE214-75`). | **Tác động:** Trung bình → Cao ở G4/G5 (`AT-09`, `AT-30`). **Xử lý:** Đưa 2 điểm mở của PR `#74` ra chốt ngay trong Sprint 2 Review (`#98` — BA xác nhận vai trò Fanpage + mở/gắn follow-up `media-service`); đưa `TD-FE-02` & `TD-POST-05` vào phạm vi kiểm tra của `#91` (`SE214-50`) và `#88` (`SE214-48`). |
| **2. Rating & Attributes** | Đã merge: `SE214-31` công thức `P = 50% A + 50% C` & trọng số `log₂` (PR `#63` `c543e42`), `SE214-32` cooldown 30 ngày + 2 lượt sửa REVIEW (PR `#53` `0bb483f`), `SE214-63` 2 lượt sửa SHARE (PR `#70` `7cb62f9`), `SE214-60` Place đóng cửa (PR `#69` `0b6bf16`). | **Chưa triển khai toàn bộ nhánh 12 thuộc tính & Ưu/Nhược điểm:** `#78` (`SE214-33`, Tú), `#79` (`SE214-34`, Thiên Sơn), `#80` (`SE214-36`, Thiên Sơn) đang `To Do`. Nợ `TD-POST-04` (`summaryVersion` giảm khi hard-delete REVIEW). Chưa chạy bộ nghiệm thu G3 (`#81`). | **Tác động:** Cao — chặn cổng G3 (`AT-25`–`AT-29`). **Xử lý:** Ưu tiên `#78` trước ngày `30/11`; Tiến Sơn chạy trước phần nghiệm thu Rating/Cooldown/Privacy trong `#81`; đưa `TD-POST-04` vào `#91`. |
| **3. Migration & Data Integrity** | Đã merge Flyway V1–V6 (`SE214-13` PR `#15` `febbfdf`, `SE214-31` PR `#63` `c543e42`). CI trên `origin/main` `9f553ba` (run [`45610988559`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45610988559)) chạy PostgreSQL 18.7 thật: `post-service` đạt **379/379 PASS, 0 skipped** — gồm **7/7** `PostMigrationPostgresTest`, **5/5** `G2GateAcceptancePostgresTest`, **2/2** `PlaceLinkedPostTransactionBoundaryTest` *(trước khi merge PR `#77`, `04e3b37` run `45599838155` đạt **374/374 PASS**)*. `TD-POST-01` & `TD-FP-01` đã xử lý tại PR `#73` (`04e3b37`). | `TD-POST-01` còn phần nhỏ ở `updateReview()`/`updateShare()` vẫn gọi Feign trong `@Transactional`. Hai lớp tích hợp đang **skipped** trên CI vì thiếu hạ tầng ngoài: `PostDiscardedMongoTest` (`3` ca ở `notification-service`, thiếu `NOTIFICATION_TEST_MONGO_URI`) và `LegacyPostMediaMigrationMinioTest` (`1` ca ở `media-service` `52 PASS / 1 skipped`, thiếu `MEDIA_TEST_MINIO_URL`). Migration mới (nếu `#78` hoặc `#82` cần thêm bảng/cột) phải giữ nguyên V1–V6 và chạy không skip trên CI. | **Tác động:** Trung bình. **Xử lý:** Bổ sung kiểm tra `PostDiscardedMongoTest` khi có MongoDB thật và `LegacyPostMediaMigrationMinioTest` khi có MinIO/S3 thật ở G4/G5; bắt buộc migration mới tăng từ `V7+`. |
| **4. Auth & Gateway** | Đã merge: `SE214-19` phiên đăng nhập (PR `#14` `f9a612e`), `SE214-20` OTP 10 phút / 5 lần sai (PR `#23` `7337ef6`), `SE214-61` đăng ký Email + SĐT (PR `#21` `6e520c3`), `SE214-39` Rate limit & Trace-ID (PR `#68` `76e44f6`), `TD-GW-01..03` & `TD-AUTH-02` (PR `#73` `04e3b37`). | Còn mở: `TD-AUTH-01` (chuẩn hóa lỗi `/confirm` OTP — **hoãn** chờ PO/PM duyệt đổi contract vì đang chốt 429), `TD-FE-01` (xử lý 403 tạm thời/backoff refresh phía FE). Chưa review bảo mật JWT toàn hệ thống (`#88` / `SE214-48`). | **Tác động:** Thấp hiện tại, Cao khi chốt G4. **Xử lý:** Giữ nguyên baseline 429 cho `SE214-20` (không tự đổi contract); đưa `TD-FE-01` vào `#92` (`SE214-51`) và rà JWT toàn tuyến ở `#88`. |
| **5. Chat Gate (WebSocket STOMP)** | Chỉ có baseline hạ tầng G0 (`chat-service` MongoDB + route Gateway). **Chưa có triển khai tính năng Chat Request P0.** | **CHƯA ĐẠT CỔNG P0:** `#84` (`SE214-44`, Tú — Backend STOMP request/accept/reject) và `#85` (`SE214-45`, Thiên Sơn — UI hộp yêu cầu tin nhắn) đều đang `To Do`. Theo SRS & `PB-58`, **không được kết luận Chat P0 đạt nếu live smoke trên backend thật (`#87`, `AT-35`–`AT-37`) chưa pass**. | **Tác động:** **Rất cao (Critical Path G4/G5).** **Xử lý:** Theo dõi như blocker ưu tiên 1 từ ngày `26/11`; yêu cầu Tú chốt contract STOMP sớm để Thiên Sơn ghép `#85` song song, kiểm tra live smoke trước `03/12`. |

---

## 4. Log Blocker hiện hành (cập nhật 25/11/2026)

| Mã | Mức độ | Mô tả Blocker | Issue / Cổng bị chặn | Người xử lý | Bước tiếp theo cụ thể | Mốc kiểm tra lại | Trạng thái |
| :--- | :---: | :--- | :--- | :--- | :--- | :---: | :--- |
| **`BLK-01`** | **Cao (P0)** | VM Azure staging (`doan1-165c7def.centralindia.cloudapp.azure.com`) đang tắt, cờ `STAGING_DEPLOY_ENABLED` chưa bật (`docs/SE214-28-CD.md`), và chưa có bản build gắn **Google Maps API key thật**. | Đóng hẳn `#36` (`SE214-29`), nghiệm thu live `#34` (`SE214-24`), `#37` (`SE214-30`), và lộ trình `#93` (`SE214-52`) | Minh (`@BlueSilhouette26`), Tú (`@NguyenAnhTuM10`) | 1) TL xác nhận phương án bật staging hay chạy backend + Maps key trên máy tích hợp để chốt G2; 2) Minh bật VM / cấp cấu hình môi trường & Google Maps key thử nghiệm để chạy 5 bước smoke cuối trong `docs/SE214-29-nghiem-thu.md`. | `27/11/2026` | **Đang mở** |
| **`BLK-02`** | **Trung bình (P0)** | [PR #77](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/pull/77) (`SE214-29`) đã được `@BoyinGlasses` rà soát và **squash merge vào `main` tại `9f553ba`** (CI `45610988559` PASS), nhưng cổng G2 vẫn chưa đóng chính thức vì `#37` (`SE214-30`) chưa có biên bản chốt commit SHA & hợp đồng OpenAPI bàn giao sang G3. | `#37`, tiền điều kiện đóng G2 cho `#81` (G3) | Tú (`@NguyenAnhTuM10`) | Tú hoàn tất `#37` (`SE214-30`), ghi nhận commit SHA (`9f553ba`) và bản contract/OpenAPI đã thống nhất để chuyển giao G3. | `27/11/2026` | **Đang mở (đã gỡ phần PR #77)** |
| **`BLK-03`** | **Cao (P0)** | 2 đầu việc backend gốc của Sprint 3 là `#78` (`SE214-33` — 12 thuộc tính) và `#84` (`SE214-44` — Chat STOMP) vẫn đang `To Do`, chặn toàn bộ dây chuyền FE & QA G3/G4. | `#79`, `#80`, `#81` (chờ `#78`); `#85`, `#87`, `#88` (chờ `#84`) | Tú (`@NguyenAnhTuM10`) | Chốt sớm API contract & khởi động `#78` và `#84` ngay sau khi đóng `#37` (mục tiêu mở PR trước `30/11` cho `#78` và `01/12` cho `#84`). | `28/11/2026` | **Đang mở** |
| **`BLK-04`** | **Thấp (PM)** | Jira Sprint 6 (`SE214 | Sprint 2 | 23–29/11`) vẫn ở trạng thái `future` dù đã hoàn thành 17/19 task; truy vấn `sprint = 6` kéo theo 11 issue Sprint 0/PM-BA cũ. | Báo cáo burndown/velocity trên Jira board | Tiến Sơn (`@Jandz01`) / Trường Sơn (`@robinson1712`) | Thống nhất với PO/TL việc kích hoạt & đóng gọn Sprint 2 trên Jira sau khi hoàn tất `#36` & `#37` (dự kiến `27–29/11`), rồi Start Sprint 3 đúng ngày `30/11`. | `27/11/2026` | **Đang mở** |

---

## 5. Sổ đăng ký Rủi ro & Cảnh báo trễ Sprint sớm

| Mã | Mức độ | Rủi ro & Dấu hiệu sớm | Tác động nếu xảy ra | Phương án giảm thiểu (theo `PB-58` §6) | Người theo dõi | Mốc rà soát |
| :--- | :---: | :--- | :--- | :--- | :--- | :---: |
| **`RSK-01`** | **Rất cao** | **Quá tải Frontend ở Thiên Sơn (`BoyinGlasses`) trong Sprint 3:** 9 issue / `46 SP` (5 P0: `#79, #80, #83, #85, #92` + 4 P1: `#101, #102, #104, #105`), cộng vai trò reviewer phụ. | Trễ toàn bộ UI G3/G4, đẩy dồn QA `#81`, `#87`, `#90` sát deadline `07/12`. | **Áp nguyên tắc `P0 trước P1`:** tạm dừng toàn bộ 4 issue P1 của Thiên Sơn (`#101, #102, #104, #105`) cho đến khi 5 issue P0 hoàn tất; phần lọc danh mục/điểm/tiện ích của `#80` làm trước không cần chờ `#78`. | Tiến Sơn, Thiên Sơn, PO | `30/11/2026` |
| **`RSK-02`** | **Rất cao** | **Cổ chai ở Tech Lead Tú (`NguyenAnhTuM10`):** giữ **4 task Sprint 3** (`#78, #84, #88, #91`) cộng **1 task chốt G2 thuộc Sprint 2** (`#37`) — toàn bộ thuộc critical path — đồng thời là **Reviewer chính của `24/28` issue Sprint 3**. | PR chờ review bị ùn tắc, chậm merge, hỏng chuỗi phụ thuộc FE/QA. | Duy trì phân vai reviewer phụ (`@Jandz01` & `@BoyinGlasses`) rà soát trước theo `CONTRIBUTING.md`, `docs/sprint-0/PB-57_Bien_ban_phan_vai.docx` và quy tắc review trên từng GitHub Issue để giảm tải cho Tú; giữ WIP tối đa 1–2 PR song song, ưu tiên đóng `#37` → `#78` → `#84`. | Tiến Sơn, Tú | `27/11/2026` |
| **`RSK-03`** | **Cao** | **Nguy cơ không đạt Chat P0 live smoke (`#84` → `#85` → `#87`):** WebSocket STOMP qua Gateway + MongoDB hay phát sinh lỗi cấu hình auth/CORS/subscription trên môi trường thật. | Vi phạm điều kiện cổng G4/G5 (SRS yêu cầu Chat P0 phải pass live smoke). | Chạy live smoke STOMP tối thiểu ngay khi `#84` mở PR (không đợi xong toàn bộ UI `#85`); nếu không kịp live smoke trên Azure, phải ghi rõ trạng thái thực tế trong báo cáo và xin quyết định PO/TL, tuyệt đối không ghi PASS ảo. | Tú, Tiến Sơn | `02/12/2026` |
| **`RSK-04`** | **Cao** | **Nén lịch G5 & Release trên Jira vào cùng ngày `07/12/2026`:** Toàn bộ 7 issue G5/REL (`#90`–`#96`) đều đặt deadline `07/12`, sát ngay sau hạn G3/G4 (`03–05/12`). | Thiếu thời gian fix bug P0 (`#91`, `#92`) và hồi quy toàn hệ thống (`#90`) trước khi nộp SRS (`#95`) & demo (`#94`). | 1) Làm cuốn chiếu: Tiến Sơn chạy trước phần Rating/Cooldown/Privacy của `#81` và dựng khung ma trận `AT-01`–`AT-50` của `#95`; 2) Đóng băng tính năng P1 (`#99`–`#105`) trừ khi G4 (`#88`) xanh trước `04/12`; 3) Xác nhận lại với PO mốc demo/nộp cuối trong khoảng `07–15/12` theo `PB-58`. | Tiến Sơn, Trường Sơn (PO) | `01/12/2026` |
| **`RSK-05`** | **Trung bình** | **Rủi ro triển khai Azure Production (`#93` / `SE214-52`) bị dồn về cuối Sprint 3** trong khi staging (`BLK-01`) đang tắt. | Không kịp chạy E2E trên backend/DB production cho `#90` (`SE214-49`). | Minh kiểm tra lại quota/VM Azure và cấu hình Cloudflare Workers + Supabase/MongoDB/Redis ngay từ đầu Sprint 3 (`30/11–02/12`) thay vì chờ tới `05/12`. | Minh, Tiến Sơn | `01/12/2026` |

---

## 6. Theo dõi nợ kỹ thuật còn mở (`docs/TECH_DEBT.md`)

Trong 13 mục nợ kỹ thuật từ PR `#14`–`#73`, **7/13 mục đã đóng** (PR `#73` `04e3b37` trực tiếp xử lý **6/13** mục: `TD-GW-01..03`, `TD-FP-01`, `TD-POST-01`, `TD-AUTH-02`; cộng `TD-POST-03` đã xử lý trước đó ở PR `#22` `f511d08`). Còn **6 mục cần theo dõi / đang hoãn** trong Sprint 3:

| Mã | Module | Trạng thái | Người liên quan | Kế hoạch xử lý / Issue gắn kèm |
| :--- | :--- | :--- | :--- | :--- |
| `TD-POST-04` | `post-service` (`PostService.deletePost`) | Còn nợ sau PR `#63` | Tú (`@NguyenAnhTuM10`) | Đưa vào rà soát toàn vẹn dữ liệu `#91` (`SE214-50`) để đảm bảo `summaryVersion` đơn điệu khi xóa cứng REVIEW. |
| `TD-POST-05` | `post-service` (API danh sách bài) | Để lại cho owner | Tú / Thiên Sơn | Đối chiếu hợp đồng FE/BE khi hoàn thiện `#80`/`#91` để trả đủ trường typed (`postType`, `version`, `placeId`). |
| `TD-FE-02` | `user-service` (`FriendshipService.block`) | Để lại cho owner | Tú / Hoàng | Hủy quan hệ Follow hai chiều nguyên tử khi Block ở Backend — theo dõi trong `#91` (`SE214-50`). |
| `TD-FE-01` | `frontend-web` | Để lại cho owner | Thiên Sơn (`@BoyinGlasses`) | Không đăng xuất nhầm khi gặp 403 tạm thời + backoff refresh — gom vào `#92` (`SE214-51`). |
| `TD-POST-02` | `post-service` (`PlaceReadRepository`) | Hoãn (chờ đo p95) | Trường Sơn / Tú | Chỉ tối ưu index nếu đo p95 vượt ngưỡng ở giai đoạn hồi quy G5 (`#90`). |
| `TD-AUTH-01` | `auth-service` (`/confirm` OTP) | Hoãn (chờ duyệt contract) | Minh / PO | Giữ baseline 429 đã chốt; không đổi khi chưa có quyết định đổi contract của PO/PM. |

---

## 7. Lịch cập nhật định kỳ & Nhật ký cập nhật

- **Chu kỳ cập nhật bắt buộc trong Sprint 3:** `25/11` (chốt trước Review Sprint 2) → `27/11` (chốt G2) → `30/11` (mở Sprint 3) → `03/12` (chốt G3 & G4 QA) → `05/12` (chốt fix bug G5) → `07/12` (tổng kết Sprint 3 / phát hành v1.0).

| Ngày | Phiên bản | Người cập nhật | Tóm tắt thay đổi |
| :--- | :---: | :--- | :--- |
| `25/11/2026` | `v1.0` | Tiến Sơn (`@Jandz01`) | Khởi tạo bảng tổng hợp 4 Sprint (68 issue: `38 Done / 5 In Progress / 25 To Do`), đối chiếu lệch lịch `PB-58`, rà soát 5 mảng blocker P0, ghi nhận `BLK-01`–`BLK-04`, `RSK-01`–`RSK-05` và 6 mục nợ kỹ thuật còn mở/hoãn tại `origin/main` `04e3b37`. |
| `25/11/2026` | `v1.1` | Tiến Sơn (`@Jandz01`) | Đồng bộ baseline `origin/main` `9f553ba` (run `45610988559`: `post-service` `379/379 PASS`, `11/11` Chrome E2E) sau khi PR `#77` merge; tách rõ số liệu trước/sau rebase; bổ sung 2 điểm mở Privacy từ PR `#74` (`media-service` ngữ cảnh Fanpage & xác nhận BA vai trò Fanpage); làm rõ phân bổ `4 task Sprint 3 + #37 G2` của Tú, bổ sung `media-service` (`52 PASS / 1 skipped`), đồng bộ trạng thái rà soát PR `#77` và bỏ dẫn chiếu tệp ngoài repo. |
