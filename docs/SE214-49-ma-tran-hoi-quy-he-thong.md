# SE214-49 / GitHub #90 — Ma trận hồi quy tích hợp toàn hệ thống và kế hoạch thực thi E2E (Cổng G5)

> **TRẠNG THÁI HIỆN TẠI: `HOLD_BLOCKED` — CHƯA ĐỦ ĐIỀU KIỆN SIGN-OFF CỔNG G5**
>
> Tài liệu này khóa ma trận hồi quy đầy đủ **AT-01–AT-50** (gồm toàn bộ dải **AT-01–AT-49** trong AC Issue `#90` và **AT-50** bổ sung từ SRS v1.4 rev) cùng **9 test case bổ trợ Jira (`TC-N01`–`TC-N07`, `TC-SH01`, `TC-SH02`)**, đối chiếu trung thực bằng chứng tự động đã chạy trên `origin/main` và định nghĩa kịch bản chạy End-to-End (E2E) 7 chặng trên backend + cơ sở dữ liệu thật.
> Issue `#90` được **giữ mở** (`Refs #90`) cho tới khi hoàn tất toàn bộ phụ thuộc đầu vào (`#81`, `#88`, `#91`, `#92` cùng các PR giao diện/bộ lọc `#134`–`#136`), khôi phục hạn mức GitHub Actions của tổ chức, chạy đủ các bài test MongoDB/MinIO thật và hoàn tất lượt E2E trên môi trường staging/production thật (`#93`).

---

## 1. Thông tin chung và trạng thái phụ thuộc Cổng G5

| Mục | Giá trị |
| :--- | :--- |
| **Jira / GitHub Issue** | [SE214-49](https://edison001002019.atlassian.net/browse/SE214-49) · GitHub Issue `#90` (`Refs #90`, giữ **OPEN**) |
| **Cổng / Sprint** | Cổng **G5** · Sprint 3 (`30/11–07/12/2026`) · Phạm vi **P0** · Ưu tiên `Highest` |
| **Người thực hiện** | Tiến Sơn (`@Jandz01` — TV5 Tester / QA) |
| **Reviewer** | Chính: Tú (`@NguyenAnhTuM10`, Tech Lead) · Phụ: Thiên Sơn (`@BoyinGlasses`) |
| **Baseline `origin/main`** | Commit [`33a7e7f`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/commit/33a7e7f) *(sau khi merge PR `#133` / `SE214-47` ngày `28/11/2026`)* |
| **Tài liệu căn cứ trong repo** | `docs/sprint-0/PB-08_SRS_v1.4_Ban_sach.docx`, `docs/sprint-0/PB-61_Ma_tran_truy_vet_v1.4_Ban_sach.docx`, `docs/sprint-0/PB-62_Checklist_AC_Test_Cases_v1.4_Ban_sach.docx`, `docs/sprint-0/PB-02_OpenAPI.json`, `docs/SE214-29-nghiem-thu.md`, `docs/SE214-40-nghiem-thu.md`, `docs/SE214-47-nghiem-thu.md`, `docs/TECH_DEBT.md` |

### 1.1. Điều kiện phụ thuộc trực tiếp và gián tiếp đang chặn Sign-off G5

| Phụ thuộc | Nội dung | Trạng thái hiện tại (`28/11/2026`) | Tác động tới Cổng G5 |
| :--- | :--- | :--- | :--- |
| `#81` (`SE214-40`) | Nghiệm thu Cổng G3 (Rating, Attributes, Privacy, Filter) | **OPEN** (PR `#132` đã merge tại `69d4122`; chờ `#80` Phase 2) | `TC-N04` lọc `attributeIds` / `amenityIds` còn `BLOCKED` trên `main` |
| `#80` (`SE214-36`) | Bộ lọc Place theo danh mục, điểm, tiện ích, thuộc tính | **OPEN** (Phase 1 đã merge PR `#125`; Phase 2 đang mở **PR `#135`**) | Chặn đóng `#81` và ca `TC-N04` |
| `#83` (`SE214-43`) | Giao diện quản lý Fanpage (xác minh, vai trò, hồ sơ, phản hồi) | **OPEN** (Phase 1 đã merge PR `#109`; Phase 2 đang mở **PR `#136`**) | Chặn E2E giao diện Fanpage (`AT-09`, `AT-31`–`AT-34`, `AT-48`) và đóng `#87` |
| `#85` (`SE214-45`) | Giao diện nhắn tin thời gian thực và hộp Chat request | **OPEN** (đang mở **PR `#134`**) | Chặn E2E giao diện Chat (`AT-35`–`AT-37`) và đóng `#87` |
| `#87` (`SE214-47`) | Kiểm thử Fanpage và nhắn tin (Cổng G4) | **OPEN** (PR `#133` đã merge tại `33a7e7f`; chờ `#83`, `#85`, re-run CI & MongoDB thật) | Chặn xác nhận phạm vi có điều kiện **Chat P0** (`NFR-12`) |
| `#88` (`SE214-48`) | Review bảo mật JWT, phân quyền đa actor và hợp nhất nhánh G4 | **OPEN** (Tú `@NguyenAnhTuM10`) | Chặn sign-off bảo mật toàn tuyến trước G5 |
| `#91` (`SE214-50`) | Sửa lỗi P0 về riêng tư và toàn vẹn dữ liệu (Backend) | **OPEN** (Tú `@NguyenAnhTuM10`) | Cần chốt các điểm mở PR `#74`, `TD-POST-04`, `TD-POST-05`, `TD-FE-02` và mọi lỗi P0 phát sinh |
| `#92` (`SE214-51`) | Sửa lỗi giao diện và trải nghiệm (Frontend) | **OPEN** (đã merge PR `#108`, `#123`; giữ mở tới G5) | Cần chạy lại luồng UI sau khi `#134`–`#136` merge |
| `#93` (`SE214-52`) | Triển khai Azure Production và smoke test hạ tầng thật | **OPEN** (đang mở **PR `#137`**; VM Azure `BLK-01` chưa bật) | Cần hạ tầng thật + Google Maps API key thật để hoàn tất E2E live |
| **Hạn mức GitHub Actions tổ chức** | Billing / spending limit của org `Social-media-sharing-location` | **BLOCKED** từ `27/11/2026 11:48 UTC` (`steps = 0`) | Chặn re-run CI cho `33a7e7f` (bản sửa echo `G4ChatStompLiveAcceptanceTest` tại `2aa1d81`/`bf2a455`) và các PR `#134`–`#139` |

### 1.2. Quy ước trạng thái trung thực (chống ghi `PASS` ảo)

Theo nguyên tắc nghiệm thu của SRS v1.4 (`NFR-12`) và Checklist `SE214-72`:

- **Cột `CI tự động (PG 18.7 / FE)`:** Phản ánh kết quả thực thi tự động đã được xác minh trên GitHub Actions CI tại các Run ID thật (`45610988559`, `45973603107`, `45986226703`, `45987418741`, `45992368739`).
  - `PASS`: Đã chạy xanh trên CI với PostgreSQL 18.7 thật hoặc bộ test tự động tương ứng.
  - `BLOCKED`: Chưa có kết quả CI xanh trên `main` (do nhánh tính năng đang mở PR, do dịch vụ ngoài như MongoDB/MinIO đang `skipped`, hoặc do chờ re-run CI khi mở hạn mức GitHub Actions của tổ chức).
- **Cột `Cổng G5 (E2E backend + DB thật)`:** Phản ánh mức độ sẵn sàng ký nghiệm thu G5 (`#90`):
  - `PASS`: Chỉ ghi khi đã chạy đủ toàn tuyến trên môi trường tích hợp thật (backend + PostgreSQL + MongoDB + Redis + Kafka + MinIO + Next.js + Google Maps key thật) sau khi `#81`, `#88`, `#91`, `#92` hoàn tất. *(Hiện tại: **0/50 AT** đạt `PASS` G5 live.)*
  - `BLOCKED`: Đang bị chặn bởi phụ thuộc `#81`/`#88`/`#91`/`#92`/`#93`, PR `#134`–`#136`, hạn mức GitHub Actions hoặc hạ tầng staging/MongoDB/MinIO/Maps key thật.
  - `FAIL`: Tái hiện lỗi sai lệch SRS v1.4 trên bản build đang kiểm. *(Hiện tại: **0 ca** `FAIL` mới xác nhận trên `33a7e7f`; riêng `AT-35`/`AT-36` bị fail ở `G4ChatStompLiveAcceptanceTest.ac2_*` trên Run `45992368739` tại bước Accept → nhắn STOMP 2 chiều đã được sửa ở `2aa1d81` và race echo block `AT-37` sửa ở `bf2a455`, đang chờ re-run CI.)*
- **Phạm vi có điều kiện P0 — Chat (`AT-35`, `AT-36`, `AT-37`):** Được gắn nhãn rõ **`CONDITIONAL P0 — BLOCKED (CHƯA XÁC MINH LIVE)`** theo `SRS NFR-12` cho đến khi re-run CI xanh `G4ChatStompLiveAcceptanceTest`, chạy `ChatRequestStompSmokeTest` trên MongoDB thật (`RUN_NATIVE_MONGO_TESTS=true`), merge UI `#85` (PR `#134`) và hoàn tất live smoke trên backend thật.

---

## 2. Ma trận hồi quy toàn hệ thống (AC1 — `AT-01`–`AT-50` & `TC-N01`–`TC-N07`, `TC-SH01`–`TC-SH02`)

### 2.1. Thống kê tổng hợp tại baseline `33a7e7f`

| Nhóm kiểm thử | Tổng số | CI tự động `PASS` | CI tự động `BLOCKED` | `FAIL` xác nhận | G5 Live E2E `PASS` | G5 Live E2E `BLOCKED` | Ghi chú trọng tâm |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :--- |
| **AT-01–AT-09** (Place, Proposal, Post, Privacy) | 9 | 9 | 0 | 0 | 0 | 9 | `AT-09` chờ UI `#83` (PR `#136`) & 2 điểm mở PR `#74`; `AT-06`/`AT-30` chờ MinIO live |
| **AT-10–AT-24** (Rating, Cooldown, Edit REVIEW) | 15 | 15 | 0 | 0 | 0 | 15 | Theo dõi `TD-POST-04` (`summaryVersion` hard-delete) & `TD-POST-01` trong `#91` |
| **AT-25–AT-30** (12 Attributes, Ưu/Nhược, Media Privacy) | 6 | 6 | 0 | 0 | 0 | 6 | `AT-30` chờ MinIO thật (`LegacyPostMediaMigrationMinioTest` 1 ca skipped) & PR `#74` |
| **AT-31–AT-34, AT-48** (Fanpage Verify, Role, Reply) | 5 | 5 | 0 | 0 | 0 | 5 | Backend PG 18.7 xanh (Run `45992368739`); chờ UI `#83` (PR `#136`) |
| **AT-35–AT-37** *(Phạm vi có điều kiện P0 — Chat & Block)* | 3 | 1 | 2 (`AT-35`, `AT-36`) | 0 | 0 | 3 | `AT-35`/`AT-36` chờ re-run CI `G4ChatStompLiveAcceptanceTest` sau `2aa1d81` (và `bf2a455` cho race echo block `AT-37`); cả 3 ca chờ MongoDB thật, UI `#85` (PR `#134`), `TD-FE-02` & live smoke (`NFR-12`) |
| **AT-38–AT-40** (Search, Migration, Admin Moderation) | 3 | 3 | 0 | 0 | 0 | 3 | Chờ diễn tập restore Azure (`#93`) & đo p95 `TD-POST-02` |
| **AT-41–AT-46** (Google Maps Pin, Directions, Fallback) | 6 | 6 | 0 | 0 | 0 | 6 | `AT-42`, `AT-45`, `AT-46` bắt buộc kiểm trên bản build có Google Maps API key thật (`BLK-01`) |
| **AT-47, AT-49, AT-50** (SHARE 2 lượt, PERM_CLOSED, Register) | 3 | 3 | 0 | 0 | 0 | 3 | `AT-50` bổ sung từ SRS v1.4 rev; `auth-service` 87/87 PASS trên CI |
| **Tổng cộng 50 AT chính thức (`AT-01`–`AT-50`)** | **50** | **48** | **2** | **0** | **0** | **50** | **Chưa đủ điều kiện Sign-off G5 (`HOLD_BLOCKED`)** |
| **Test case bổ trợ Jira (`TC-N01`–`N07`, `TC-SH01`–`SH02`)** | **9** | **7** | **2** (`TC-N02`, `TC-N04`) | **0** | **0** | **9** | `TC-N02` thiếu 6 ca MongoDB thật; `TC-N04` Phase 2 (`attributeIds`/`amenityIds`) chờ PR `#135` (`#80`) |

---

### 2.2. Bảng chi tiết 50 AT chính thức (`AT-01`–`AT-50`)

#### Nhóm 1 — Place, Proposal, Post và Quyền riêng tư (`AT-01`–`AT-09`)

| Mã AT | Hành vi nghiệm thu (SRS v1.4) | FR / BR / D | Jira | CI tự động (PG 18.7 / FE) | G5 Live E2E | Bằng chứng CI đã xác minh & Lý do chặn G5 |
| :--- | :--- | :--- | :--- | :---: | :---: | :--- |
| **AT-01** | Proposal thiếu ảnh → `422` validation, không tạo `PlaceProposal` | FR-05; BR-33 | SE214-22 | **PASS** | **BLOCKED** | `ProposalApiTest`, `G2GateAcceptancePostgresTest.scenario1_*`, `test_connected_g2_gate.py` (Run `45610988559`, `45986226703`). Chờ E2E staging `#93`. |
| **AT-02** | `REVIEW` gắn Proposal `PENDING` có `publishStatus=PENDING_PLACE`, không lộ Feed/Search/Place/API người khác | FR-06; BR-14, BR-34 | SE214-22, SE214-26 | **PASS** | **BLOCKED** | `PlaceLinkedPostPostgresTest`, `G2GateAcceptancePostgresTest.scenario2_*`, `test_connected_g2_gate.py` (Run `45610988559`). Chờ E2E staging `#93`. |
| **AT-03** | Admin approve lặp Proposal → đúng 1 `Place`, mỗi bài chờ publish đúng 1 lần; quyết định ngược → `409 PROPOSAL_ALREADY_DECIDED` | FR-06; BR-34 | SE214-25 | **PASS** | **BLOCKED** | `ProposalDecisionPostgresTest`, `G2GateAcceptancePostgresTest.scenario2_*` (Run `45610988559`). Chờ E2E staging `#93`. |
| **AT-04** | Admin reject Proposal → Post chờ `DISCARDED`, tác giả nhận thông báo, không publish | FR-06; BR-34 | SE214-25 | **PASS** | **BLOCKED** | `G2GateAcceptancePostgresTest.scenario3a_*`, `NotificationEventListenerTest.onPostDiscarded_*` (Run `45610988559`). `PostDiscardedMongoTest` (3 ca) skipped trên CI → chờ MongoDB thật. |
| **AT-05** | `SHARE` kèm `authorScore` → `422`; `REVIEW` thiếu sao → `422 INVALID_REVIEW_SCORE`; đổi `PostType` bị từ chối | FR-08; BR-24, BR-26 | SE214-26, SE214-27 | **PASS** | **BLOCKED** | `PlaceLinkedPostPostgresTest`, `test_connected_share_review.py` (Run `45610988559`, `45986226703`). Chờ E2E staging `#93`. |
| **AT-06** | `REVIEW FRIENDS` đọc bởi Guest/Stranger tại Place: `author=null`, `Người dùng ẩn danh`, `permissions=false`, react/comment `403`, rate `REVIEW_NOT_RATEABLE` | FR-09; BR-05, BR-09 | SE214-37, SE214-62 | **PASS** | **BLOCKED** | `G3GateAcceptancePostgresTest.ac3_*`, `FriendsReviewAnonymityTest`, `G3CommentPrivacyAcceptancePostgresTest`, `G3ReactionPrivacyAcceptancePostgresTest` (Run `45986226703`). Chờ `#88` & E2E staging. |
| **AT-07** | Stranger xem Feed, Profile tác giả và Search → không trả `REVIEW FRIENDS` | FR-09; BR-09 | SE214-37 | **PASS** | **BLOCKED** | `G3GateAcceptancePostgresTest.ac3_*`, `G3FeedPrivacyAcceptanceTest`, `test_connected_social_privacy.py`, `test_connected_profile_access.py` (Run `45986226703`). Chờ `#88` & E2E staging. |
| **AT-08** | Follow-only (chưa kết bạn) không thấy `SHARE FRIENDS`, chỉ thấy `REVIEW FRIENDS` ẩn danh tại Place | FR-02, FR-09; BR-09 | SE214-38, SE214-64 | **PASS** | **BLOCKED** | `G3GateAcceptancePostgresTest.ac3_*`, `FollowBlockEnforcementTest`, `G3FeedPrivacyAcceptanceTest` (Run `45986226703`). Chờ `#88` & E2E staging. |
| **AT-09** | Official Fanpage đúng Place thấy tác giả `REVIEW FRIENDS`; Fanpage Place khác chỉ thấy bản ẩn danh | FR-17, FR-18; BR-09, BR-10 | SE214-41, SE214-42, SE214-37 | **PASS** | **BLOCKED** | `G3GateAcceptancePostgresTest.ac3_*` (Run `45986226703`), `G4FanpageAcceptancePostgresTest` (Run `45992368739`). Chờ UI `#83` (PR `#136`), chốt 2 điểm mở PR `#74` (media ngữ cảnh Fanpage & vai trò Fanpage) và `#88`. |

#### Nhóm 2 — Rating, Cooldown, Sửa REVIEW và REVIEW mới nhất (`AT-10`–`AT-24`)

| Mã AT | Hành vi nghiệm thu (SRS v1.4) | FR / BR / D | Jira | CI tự động (PG 18.7 / FE) | G5 Live E2E | Bằng chứng CI đã xác minh & Lý do chặn G5 |
| :--- | :--- | :--- | :--- | :---: | :---: | :--- |
| **AT-10** | Fixture `F-1` (`A=4, n=0`): `P=4`, `w=1`, `communityAverage=null` | FR-13; BR-01 | SE214-31 | **PASS** | **BLOCKED** | `G3GateAcceptancePostgresTest.ac1_*`, `ReviewScoringTest`, `ReviewRatingPostgresTest` (Run `45986226703`). Chờ E2E staging `#93`. |
| **AT-11** | Fixture `F-2` (`A=4`, votes `[5,3]`): `C=4`, `P=4`, `w=1+log₂3≈2.585`, không làm tròn trung gian | FR-13; BR-02, BR-03 | SE214-31 | **PASS** | **BLOCKED** | `G3GateAcceptancePostgresTest.ac1_*`, `ReviewRatingPostgresTest` (Run `45986226703`). Chờ E2E staging `#93`. |
| **AT-12** | Đổi Community Rating `5→3` (Fixture `F-2`): `n` giữ nguyên `2`, `C=3`, `P=3.5` | FR-12; BR-06 | SE214-31 | **PASS** | **BLOCKED** | `G3GateAcceptancePostgresTest.ac1_*`, `ReviewRatingPostgresTest` (Run `45986226703`). Chờ E2E staging `#93`. |
| **AT-13** | Tác giả tự vote trên REVIEW của chính mình → `403 SELF_RATING_NOT_ALLOWED`, `n` không đổi | FR-12; D-01 | SE214-31 | **PASS** | **BLOCKED** | `G3GateAcceptancePostgresTest.ac2_*`, `ReviewRatingServiceTest` (Run `45986226703`). Chờ E2E staging `#93`. |
| **AT-14** | Fixture `F-4`/`F-7`: Xóa `R2` mới nhất → `R` fallback về `R1` (`3.5`); tạo REVIEW mới `< 30×24h` → `409 REVIEW_COOLDOWN` | FR-11, FR-13; BR-08, BR-22 | SE214-31, SE214-32 | **PASS** | **BLOCKED** | `G3GateAcceptancePostgresTest.ac1_*` & `ac2_*`, `PlaceLinkedPostPostgresTest` (Run `45986226703`). Theo dõi `TD-POST-04` (`summaryVersion` khi xóa cứng) ở `#91`. |
| **AT-15** | Publish REVIEW mới → `edit_count=0`, `remainingEdits=2` | FR-10; BR-44 | SE214-32 | **PASS** | **BLOCKED** | `G3GateAcceptancePostgresTest.ac2_*`, `PlaceLinkedPostPostgresTest` (Run `45986226703`). Chờ E2E staging `#93`. |
| **AT-16** | `PATCH` chỉ đổi `content` khi `edit_count=0` → `200`, `edit_count=1`, `remainingEdits=1`, `P`/`R` không đổi | FR-10; BR-44 | SE214-32 | **PASS** | **BLOCKED** | `G3GateAcceptancePostgresTest.ac2_*`, `post-typed-edit.test.mjs` (Run `45986226703`). Chờ E2E staging `#93`. |
| **AT-17** | Một `PATCH` đổi đồng thời `authorScore` + `attributes` khi `edit_count=1` → `edit_count=2` (+1), tính lại `P`, `R` và thuộc tính | FR-10; BR-44 | SE214-32, SE214-33 | **PASS** | **BLOCKED** | `G3GateAcceptancePostgresTest.ac2_*` & `ac3_*`, `PlaceAttributesPostgresTest` (Run `45986226703`). Chờ E2E staging `#93`. |
| **AT-18** | Khi `edit_count=2`, `PATCH` sửa bất kỳ trường nào → `409 REVIEW_EDIT_LIMIT_REACHED`, không trường nào đổi | FR-10; BR-44 | SE214-32 | **PASS** | **BLOCKED** | `G3GateAcceptancePostgresTest.ac2_*`, `PlaceLinkedPostPostgresTest` (Run `45986226703`). Chờ E2E staging `#93`. |
| **AT-19** | Fixture `F-6`: 2 `PATCH` đồng thời khác `Idempotency-Key` khi còn 1 lượt → đúng 1 `200` (`edit_count=2`) & 1 `409`; retry cùng key trả lại kết quả cũ | FR-10, FR-22; BR-44 | SE214-32 | **PASS** | **BLOCKED** | `G3GateAcceptancePostgresTest.ac2_*` (`CountDownLatch` trên PG 18.7, Run `45986226703`). Chờ `#91` rà `TD-POST-01` (`updateReview` Feign) & E2E staging. |
| **AT-20** | `PATCH` đổi `placeId` hoặc `postType` của REVIEW đã publish → bị từ chối, giữ nguyên `edit_count` & cooldown | FR-10, FR-11; BR-21, BR-44 | SE214-32 | **PASS** | **BLOCKED** | `PlaceLinkedPostPostgresTest`, `PostControllerPayloadTest` (Run `45986226703`). Chờ E2E staging `#93`. |
| **AT-21** | User B (không phải tác giả) `PATCH` REVIEW của A → `403 PERMISSION_DENIED`, `edit_count` không đổi | FR-09, FR-10; BR-09, BR-44 | SE214-32 | **PASS** | **BLOCKED** | `PlaceLinkedPostPostgresTest`, `G3GateAcceptancePostgresTest` (Run `45986226703`). Chờ `#88` & E2E staging. |
| **AT-22** | REVIEW chờ trên Proposal bị trùng cooldown 30 ngày khi Admin duyệt → `DISCARDED` + thông báo `retryAt`, không `PENDING_CONFLICT` | FR-06, FR-11; D-03 | SE214-25, SE214-32 | **PASS** | **BLOCKED** | `G2GateAcceptancePostgresTest.scenario3b_*`, `ProposalDecisionPostgresTest`, `NotificationEventListenerTest.onPostDiscarded_reviewCooldown_*` (Run `45610988559`). `PostDiscardedMongoTest` chờ MongoDB thật. |
| **AT-23** | Place `TEMPORARILY_CLOSED`: tạo `SHARE` được; tạo `REVIEW` → `409 PLACE_CLOSED`; giữ điểm `R` cũ | FR-21; BR-40 | SE214-60 | **PASS** | **BLOCKED** | `PlaceClosureRulesTest`, `PlaceLinkedPostPostgresTest` (Run `45986226703`). Chờ E2E staging `#93`. |
| **AT-24** | Fixture `F-3`/`F-4`: chỉ `R2` mới nhất của X tính `R=4.25`, `R1` vẫn hiện; gỡ `R2` → fallback `R=3.5` | FR-13; BR-08 | SE214-31 | **PASS** | **BLOCKED** | `G3GateAcceptancePostgresTest.ac1_*`, `ReviewRatingPostgresTest`, `ModerationAuditPostgresTest` (Run `45986226703`). Chờ E2E staging `#93`. |

#### Nhóm 3 — 12 Thuộc tính chuyên sâu và Quyền riêng tư Media (`AT-25`–`AT-30`)

| Mã AT | Hành vi nghiệm thu (SRS v1.4) | FR / BR / D | Jira | CI tự động (PG 18.7 / FE) | G5 Live E2E | Bằng chứng CI đã xác minh & Lý do chặn G5 |
| :--- | :--- | :--- | :--- | :---: | :---: | :--- |
| **AT-25** | Tác giả X có 2 REVIEW cùng trả lời 1 thuộc tính → chỉ câu trả lời của REVIEW mới nhất hiệu lực, `n` chỉ tính 1 lần | FR-15; BR-32; D-02 | SE214-33 | **PASS** | **BLOCKED** | `PlaceAttributesPostgresTest`, `G3GateAcceptancePostgresTest.ac3_*` (Run `45986226703`). Chờ E2E staging `#93`. |
| **AT-26** | Sửa `R_old` đổi điểm thuộc tính không lấn vị trí hiệu lực của `R_new` | FR-15; D-02 | SE214-33 | **PASS** | **BLOCKED** | `PlaceAttributesPostgresTest`, `G3GateAcceptancePostgresTest.ac3_*` (Run `45986226703`). Chờ E2E staging `#93`. |
| **AT-27** | Fixture `F-5`: `[5,4,2,3]` (50%) bị ẩn; thêm `5` (60%) → Ưu; `[1,2,2,4]` (75% tiêu cực) → Nhược; hiển thị `n` và `average` | FR-16; BR-41, BR-42 | SE214-33, SE214-34 | **PASS** | **BLOCKED** | `PlaceAttributesAggregationTest`, `G3GateAcceptancePostgresTest.ac3_*`, `place-attributes-summary.test.mjs`, `test_connected_place_attributes.py` (Run `45986226703`). Chờ đóng `#79` & E2E staging. |
| **AT-28** | Bấm `+` (`expanded=true`): hiện đủ 7 Ưu + 3 Nhược trong 2 nhóm, ẩn 2 thuộc tính chưa phân loại, không có nhóm trung tính | FR-16; BR-43 | SE214-34 | **PASS** | **BLOCKED** | `place-attributes-summary.test.mjs`, `test_connected_place_attributes.py` (Run `45986226703`, sau merge PR `#124` `2564dfe`). Chờ E2E staging `#93`. |
| **AT-29** | Xem mặc định (`expanded=false`): tối đa 5 Ưu (xếp theo số người tích cực rồi tỷ lệ) + 2 Nhược, `hasMore=true` | FR-16; D-05 | SE214-34 | **PASS** | **BLOCKED** | `PlaceAttributesPostgresTest`, `G3GateAcceptancePostgresTest.ac3_*`, `test_connected_place_attributes.py` (Run `45986226703`). Chờ E2E staging `#93`. |
| **AT-30** | Cho đổi `FRIENDS→PUBLIC`, từ chối `PUBLIC→FRIENDS` (`409 VISIBILITY_DOWNGRADE_NOT_ALLOWED`); URL media `FRIENDS` trả `403/404` cho outsider không lộ metadata | FR-09; BR-09 | SE214-37, SE214-62 | **PASS** | **BLOCKED** | `G3GateAcceptancePostgresTest.ac3_*`, `G3MediaPrivacyAcceptanceTest`, `post-visibility-upgrade.test.mjs`, `test_connected_private_media.py` (Run `45986226703`). Chờ `LegacyPostMediaMigrationMinioTest` (MinIO thật), chốt điểm mở media Fanpage (PR `#74`) và `#88`. |

#### Nhóm 4 — Fanpage, Chat (Phạm vi có điều kiện P0), Block, Search, Migration, Moderation (`AT-31`–`AT-40`)

| Mã AT | Hành vi nghiệm thu (SRS v1.4) | FR / BR / D | Jira | CI tự động (PG 18.7 / FE) | G5 Live E2E | Bằng chứng CI đã xác minh & Lý do chặn G5 |
| :--- | :--- | :--- | :--- | :---: | :---: | :--- |
| **AT-31** | Admin thường của Fanpage tự nâng lên `OWNER` → `403`; chỉ Platform `ADMIN` được chuyển `OWNER` | FR-17; BR-16, F03 | SE214-42 | **PASS** | **BLOCKED** | `G4FanpageVerificationAndRolePostgresTest` (Run `45992368739`, `fanpage-service` 92/92). Chờ UI `#83` (PR `#136`) & review bảo mật `#88`. |
| **AT-32** | Place đã có Official Fanpage → hồ sơ xác minh thứ hai đánh dấu `CONFLICT` (`409`), không bao giờ có 2 Official Fanpage | FR-17; BR-16 | SE214-41 | **PASS** | **BLOCKED** | `G4FanpageVerificationAndRolePostgresTest`, `FanpageVerificationServiceTest` (Run `45992368739`). Chờ UI `#83` (PR `#136`) & E2E staging. |
| **AT-33** | Fanpage Manager gọi API sửa/xóa `REVIEW` của User → `403 PERMISSION_DENIED` | FR-18; BR-10 | SE214-42 | **PASS** | **BLOCKED** | `G4FanpageAcceptancePostgresTest`, `FanpageReviewReplyAndGovernancePostgresTest` (Run `45992368739`, `post-service` 401/401). Chờ UI `#83` (PR `#136`) & `#88`. |
| **AT-34** | Fanpage phản hồi `REVIEW FRIENDS`: Friend xem bình thường; outsider xem ẩn danh tại Place không tương tác được, không lộ `authorId`/profile/media; cấm phản hồi Place khác | FR-18; BR-10 | SE214-42 | **PASS** | **BLOCKED** | `G4FanpageAcceptancePostgresTest`, `FanpageReviewReplyAndGovernancePostgresTest` (Run `45992368739`). Chờ UI `#83` (PR `#136`) & `#88`. |
| **AT-35** *(CONDITIONAL P0 — Chat Gate)* | Stranger & Fanpage gửi chat request (`PENDING`); gửi message trực tiếp hoặc gọi thẳng API tạo `Conversation` trước Accept → từ chối | FR-19; BR-10 | SE214-44, SE214-45 | **BLOCKED** *(chờ re-run CI)* | **BLOCKED** *(CHƯA XÁC MINH LIVE — NFR-12)* | `G4ChatWebSocketSecurityGuardTest` (3/3) & `G4GatewayWebSocketSecurityTest` (10/10) PASS tại Run `45992368739` (`d700ddb`); toàn bộ `G4ChatStompLiveAcceptanceTest.ac2_*` (phủ cả `AT-35` và `AT-36`) đã sửa echo tại `2aa1d81` (merged `33a7e7f`), bị chặn re-run do quota Actions org. Bắt buộc thêm: chạy `ChatRequestStompSmokeTest` trên MongoDB thật, merge UI `#85` (PR `#134`) và live smoke staging. |
| **AT-36** *(CONDITIONAL P0 — Chat Gate)* | Chat request `PENDING`: Accept → mở conversation & nhắn 2 chiều; Reject → không mở conversation, không gửi được tin | FR-19; BR-10 | SE214-44, SE214-45 | **BLOCKED** *(chờ re-run CI sau `2aa1d81`)* | **BLOCKED** *(CHƯA XÁC MINH LIVE — NFR-12)* | Tại Run `45992368739` (`d700ddb`), `G4ChatStompLiveAcceptanceTest.ac2_strangerAndFollowerRequestRejectRetryAcceptAndOfficialFanpageIdentityIsolation` thất bại ngay tại bước Accept → nhắn STOMP 2 chiều (`AT-36`, khiến suite đạt 2/3); lỗi echo đã sửa ở `2aa1d81` nhưng chưa thể re-run CI trên `33a7e7f` do hết quota Actions org. *(Riêng `ChatWebSocketStompIntegrationTest` trước PR `#133` đạt PASS trên Run `45986226703` / `45988271724`.)* Chặn G5 do chờ re-run CI, MongoDB thật (`RUN_NATIVE_MONGO_TESTS=true`), UI `#85` (PR `#134`) và live smoke staging. |
| **AT-37** *(CONDITIONAL P0 — Block & Chat)* | A block B → chặn mọi comment, react, rate, chat request, tin nhắn STOMP và follow mới của B; giữ nguyên lịch sử cũ | FR-19; F02 | SE214-38, SE214-64 | **PASS** *(unit/PG; STOMP race fix `bf2a455` chờ re-run)* | **BLOCKED** *(CHƯA XÁC MINH LIVE — NFR-12)* | `FollowBlockEnforcementTest`, `PostBlockEnforcementTest`, `G3GateAcceptancePostgresTest`, `block-cross-module-ux.test.mjs` PASS (Run `45986226703` / `45988271724`); `G4ChatStompLiveAcceptanceTest.ac3_*` PASS trên Run `45992368739` (`d700ddb`) và đã bổ sung sửa race echo tại `bf2a455` (chờ re-run CI trên `33a7e7f`). Chặn G5 do `TD-FE-02` (hủy Follow 2 chiều nguyên tử ở `user-service` cho `#91`), UI `#85` (PR `#134`) và live smoke MongoDB thật. |
| **AT-38** | Tìm Place theo tên (`Sóc`) và địa chỉ (`Lê Lợi`); không trả Place chỉ vì từ khóa xuất hiện trong nội dung `REVIEW` (`yên tĩnh`) | FR-07; §2.4 | SE214-35 | **PASS** | **BLOCKED** | `PlaceSearchPostgresTest` (24/24 PASS), `PlaceQueryServiceTest`, `test_connected_place_filters.py` (Run `45986226703`). Theo dõi đo p95 `TD-POST-02` trên seed lớn. |
| **AT-39** | Migration versioned giữ đọc được Post legacy không mất trường; Post mới bắt buộc gắn `Place`/`Proposal` | FR-22; NFR-05 | SE214-13, SE214-26 | **PASS** | **BLOCKED** | `PostMigrationPostgresTest` (7/7 PASS), Flyway `V1`–`V7` trên PG 18.7 (Run `45986226703`, `45992368739`). Chờ diễn tập backup/restore trên hạ tầng thật (`#93`). |
| **AT-40** | `REVIEW` bị report vẫn hiển thị và tính `R` khi chờ; sau khi Admin xác nhận vi phạm → gỡ, tính lại `R` (fallback) và ghi audit log | FR-20; BR-23 | SE214-46 | **PASS** | **BLOCKED** | `ModerationAuditPostgresTest`, `ModerationServiceTest`, `AdminAuditServiceTest`, `AccountAdminPostgresTest` (`moderation-service` 31/31 PASS trên Run `45986226703` sau merge PR `#129` `f162edc`). Chờ E2E staging `#93`. |

#### Nhóm 5 — Google Maps, SHARE 2 lượt, Trạng thái Place và Đăng ký (`AT-41`–`AT-50`)

| Mã AT | Hành vi nghiệm thu (SRS v1.4) | FR / BR / D | Jira | CI tự động (PG 18.7 / FE) | G5 Live E2E | Bằng chứng CI đã xác minh & Lý do chặn G5 |
| :--- | :--- | :--- | :--- | :---: | :---: | :--- |
| **AT-41** | Kéo ghim khi tạo Proposal → lưu đúng tọa độ cuối cùng `(lat, lng)` | FR-05, FR-23; D-07 | SE214-23, SE214-22 | **PASS** | **BLOCKED** | `G2GateAcceptancePostgresTest.scenario1_*`, `test_connected_proposals.py`, `test_connected_g2_gate.py` (Run `45610988559`). Chờ kiểm trên Google Maps JS SDK thật (`BLK-01`). |
| **AT-42** | Trang chi tiết Place hiển thị ghim read-only đúng tọa độ Admin đã duyệt | FR-04, FR-23; D-07 | SE214-24 | **PASS** *(fixture)* | **BLOCKED** | `G2GateAcceptancePostgresTest.scenario2_*`, `place-map.test.mjs`, `test_connected_places.py` (Run `45610988559`). Bắt buộc xác minh với Google Maps API key thật (`BLK-01` / `#93`). |
| **AT-43** | Nút "Chỉ đường" mở đúng URL `https://www.google.com/maps/dir/?api=1&destination=10.7735%2C106.6590` | FR-23; D-07 | SE214-24 | **PASS** | **BLOCKED** | `place-detail.test.mjs`, `test_connected_places.py`, `test_connected_g2_gate.py` (Run `45610988559`). Chờ E2E staging `#93`. |
| **AT-44** | Tọa độ ngoài khoảng (`lat=91`, `lng=181`), `NaN`, hoặc đảo `lat/lng` → backend từ chối `422`, không lưu | FR-23; D-07 | SE214-22, SE214-23 | **PASS** | **BLOCKED** | `ProposalApiTest`, `G2GateAcceptancePostgresTest.scenario1_*`, `place-proposals-api.test.mjs` (Run `45610988559`). Chờ E2E staging `#93`. |
| **AT-45** | Maps API key tắt/lỗi: trang Place vẫn hiện tên, địa chỉ, Review; form đề xuất vẫn nhập được địa chỉ và Admin bổ sung ghim trước khi duyệt | FR-23; D-07; NFR-14 | SE214-23, SE214-24 | **PASS** *(chặn mạng Chrome)* | **BLOCKED** | `G2GateAcceptancePostgresTest.scenario4_*`, `test_connected_places.py`, `test_connected_g2_gate.py` (Run `45610988559`). Chờ xác minh trên build thật có key Google Maps (`BLK-01`). |
| **AT-46** | Guest mở trang Place không hiện hộp xin GPS; `R` và Review lấy từ dữ liệu SE214 | FR-23; D-07; NFR-15 | SE214-23, SE214-24 | **PASS** | **BLOCKED** | `JwtAuthenticationFilterTest`, `test_connected_places.py`, `test_connected_g2_gate.py` (`__geoCalls === 0`, Run `45610988559`). Chờ xác minh live staging (`BLK-01`). |
| **AT-47** | `SHARE` sửa tối đa 2 lượt chung (`content` + `media`), lần 3 → `409 SHARE_EDIT_LIMIT_REACHED`, độc lập bộ đếm `REVIEW` | FR-08; BR-45 | SE214-63 | **PASS** | **BLOCKED** | `ShareEditLimitTest`, `ShareControllerTest`, `PlaceLinkedPostPostgresTest`, `post-typed-edit.test.mjs` (Run `45986226703`). Chờ E2E staging `#93`. |
| **AT-48** | Manager M dùng tài khoản cá nhân được REVIEW/vote; dùng danh tính Fanpage → `403` | FR-12; BR-10 | SE214-42, SE214-31 | **PASS** | **BLOCKED** | `G4FanpageAcceptancePostgresTest`, `G4FanpageVerificationAndRolePostgresTest` (Run `45992368739`). Chờ UI `#83` (PR `#136`) & `#88`. |
| **AT-49** | Place `PERMANENTLY_CLOSED`: đọc được lịch sử; mọi hành động ghi mới (tạo/sửa/vote/comment/react/reply) → `409 PLACE_CLOSED` | FR-21; BR-37 | SE214-60 | **PASS** | **BLOCKED** | `PlaceClosureRulesTest`, `G3GateAcceptancePostgresTest.ac3_*`, `G4FanpageAcceptancePostgresTest` (Run `45986226703`, `45992368739`). Chờ E2E staging `#93`. |
| **AT-50** *(SRS v1.4 rev)* | Đăng ký thiếu SĐT/email → `422 VALIDATION_ERROR`; trùng SĐT active → `409 PHONE_ALREADY_IN_USE`; đủ email + SĐT hợp lệ → tạo tài khoản | FR-01 | SE214-61 | **PASS** | **BLOCKED** | `RegisterPhonePostgresTest`, `AuthServiceTest`, `backend-fixture-auth.test.mjs` (`auth-service` 87/87 PASS trên Run `45986226703`). Chờ E2E staging `#93`. |

---

### 2.3. Bảng 9 Test Case bổ trợ Jira (`TC-N01`–`TC-N07`, `TC-SH01`–`TC-SH02`)

| Mã TC | Mô tả AC bổ trợ (`SE214-72` §2.6) | FR / BR / D | Jira | CI tự động | G5 Live E2E | Bằng chứng & Lý do chặn |
| :--- | :--- | :--- | :--- | :---: | :---: | :--- |
| **TC-N01** | Danh sách comment & reaction của `REVIEW FRIENDS` không lộ danh tính cho outsider; outsider thử comment/react → `403` | FR-03; BR-05, BR-09 | SE214-74, SE214-65 | **PASS** | **BLOCKED** | `G3CommentPrivacyAcceptancePostgresTest` (54/54), `G3ReactionPrivacyAcceptancePostgresTest` (41/41) (Run `45986226703`). Chờ `#88` & E2E staging. |
| **TC-N02** | Thông báo về `REVIEW FRIENDS` không lộ tác giả cho outsider; không thông báo bài `PENDING_PLACE`/`DISCARDED` ra ngoài | FR-03; BR-09, BR-34 | SE214-75 | **BLOCKED** *(6 ca MongoDB skipped)* | **BLOCKED** | `NotificationEventListenerTest` & `NotificationServiceTest` (44 PASS), nhưng `PostDiscardedMongoTest` (3 ca) và `NotificationOwnershipMongoTest` (3 ca) đang `skipped` trên CI khi chưa có `NOTIFICATION_TEST_MONGO_URI`. |
| **TC-N03** | Mục đánh giá chuyên sâu mặc định đóng, mở hiện 1 thuộc tính gợi ý, thêm/bỏ tùy chọn, không ảnh hưởng `A`, chỉ tác giả nhập được | FR-14; BR-31; D-04 | SE214-33, SE214-27 | **PASS** | **BLOCKED** | `PlaceAttributesPostgresTest`, `deep-review-section.test.mjs`, `test_connected_place_attributes.py` (Run `45986226703`). Chờ E2E staging `#93`. |
| **TC-N04** | Lọc Place kết hợp `category` + `minRating ≥ 4` + tiện ích + thuộc tính Ưu dùng cùng `PlaceAttributeSummary` | FR-07; BR-28 | SE214-36 | **BLOCKED** *(Phase 2 chưa merge)* | **BLOCKED** | Phase 1 (`q`, `categoryId`, `minRating`) PASS (PR `#125` `35eec64`). Phase 2 (`attributeIds`, `amenityIds`) đang mở tại **PR `#135`** (`#80`) — trên `main` hiện trả `400` đúng rào tạm thời. |
| **TC-N05** | Một User chấm Community Rating nhiều `REVIEW` khác tác giả tại cùng một Place | FR-12; BR-07 | SE214-31 | **PASS** | **BLOCKED** | `ReviewRatingPostgresTest`, `G3GateAcceptancePostgresTest.ac1_*` (Run `45986226703`). Chờ E2E staging `#93`. |
| **TC-N06** | Tạo nhiều `SHARE` liên tiếp tại cùng Place không bị chặn bởi cooldown 30 ngày | FR-11; BR-27 | SE214-26, SE214-63 | **PASS** | **BLOCKED** | `PlaceLinkedPostPostgresTest`, `ShareControllerTest` (Run `45986226703`). Chờ E2E staging `#93`. |
| **TC-N07** | Người đề xuất Place sau khi được duyệt gọi API sửa/xóa Place → `403` | FR-05; BR-12 | SE214-22, SE214-25 | **PASS** | **BLOCKED** | `ProposalPostgresTest`, `G2GateAcceptancePostgresTest` (Run `45986226703`). Chờ `#88` & E2E staging. |
| **TC-SH01** | Retry `PATCH /api/shares/{id}` cùng `Idempotency-Key` và cùng payload → trả `200` cũ, `edit_count` không tăng | FR-08; BR-45 | SE214-63 | **PASS** | **BLOCKED** | `ShareEditLimitTest`, `PlaceLinkedPostPostgresTest` (Run `45986226703`). Chờ E2E staging `#93`. |
| **TC-SH02** | 2 `PATCH /api/shares/{id}` đồng thời khác `Idempotency-Key` khi còn 1 lượt → đúng 1 `200` (`edit_count=2`) & 1 `409` | FR-08; BR-45 | SE214-63 | **PASS** | **BLOCKED** | `ShareEditLimitTest`, `PlaceLinkedPostPostgresTest` (Run `45986226703`). Chờ `#91` rà `TD-POST-01` & E2E staging. |

---

## 3. Kịch bản thực thi End-to-End 7 chặng trên Backend + DB thật (AC2)

Toàn bộ luồng E2E dưới đây sẽ được thực thi liên mạch trên môi trường tích hợp thật (PostgreSQL 18.7 + MongoDB + Redis/Valkey + Kafka + S3/MinIO + API Gateway + 11 service + Next.js gắn Google Maps API key thật) ngay sau khi `#80`/`#83`/`#85`/`#88`/`#91`/`#92`/`#93` sẵn sàng.

### 3.1. Bộ tài khoản & vai trò kiểm thử chuẩn (7 actor)

| Mã Actor | Vai trò hệ thống | Mục đích sử dụng trong chuỗi E2E |
| :--- | :--- | :--- |
| `ACT-GUEST` | Khách chưa đăng nhập (không JWT) | Kiểm tra đọc công khai Place, ẩn danh `REVIEW FRIENDS`, không hỏi GPS (`AT-06`, `AT-42`–`AT-46`), chặn ghi (`401`) |
| `ACT-AUTHOR` | User A (tác giả đề xuất & bài viết) | Đăng ký SĐT/email, gửi Proposal, tạo `SHARE`/`REVIEW`, sửa 2 lượt, kiểm cooldown 30 ngày, nâng `FRIENDS→PUBLIC`, nhận Chat request |
| `ACT-FRIEND` | User B (bạn bè 2 chiều của A) | Đọc đầy đủ `SHARE/REVIEW FRIENDS`, chấm Community Rating, comment/react, DM trực tiếp với A |
| `ACT-STRANGER` | User C (người lạ / chỉ Follow A) | Kiểm tra không thấy `SHARE FRIENDS`, thấy `REVIEW FRIENDS` ẩn danh tại Place, bị chặn DM trực tiếp và phải gửi Chat request (`AT-06`–`AT-08`, `AT-35`–`AT-36`) |
| `ACT-BLOCKED` | User D (từng tương tác với A, sau bị A block) | Kiểm tra chặn toàn bộ comment/react/rate/follow/chat mới sau khi block nhưng giữ nguyên dữ liệu lịch sử (`AT-37`) |
| `ACT-FP-OWNER` | User E (`OWNER` Official Fanpage Place X) + `ACT-FP-ADMIN` (Admin thường) | Nộp xác minh 1:1, chống leo thang `OWNER`, phản hồi `REVIEW FRIENDS` đúng Place, kiểm tách danh tính cá nhân vs Fanpage, gửi Chat request danh tính Fanpage (`AT-09`, `AT-31`–`AT-36`, `AT-48`) |
| `ACT-ADMIN` | Platform `ADMIN` | Duyệt/từ chối Proposal idempotent, duyệt hồ sơ Fanpage (kể cả xung đột), xử lý report vi phạm, xem audit log (`AT-03`, `AT-04`, `AT-22`, `AT-32`, `AT-40`) |

### 3.2. Chuỗi thực thi 7 chặng liên mạch

| Chặng | Phạm vi & AT phủ | Bước thực thi chính (API / UI) | Đầu vào chuẩn (theo Fixtures `F-1`–`F-7`) | Kết quả mong đợi (HTTP / DB / Realtime) | Trạng thái live |
| :---: | :--- | :--- | :--- | :--- | :---: |
| **1. Auth & Gateway** | `AT-50`, `SE214-19/20/39` | `POST /api/auth/register` (thiếu SĐT, trùng SĐT, đủ email+SĐT) → `POST /api/auth/login` → refresh token → thử gửi giả `X-User-Id` & gọi `/internal/**` qua Gateway | Email + SĐT hợp lệ cho `ACT-AUTHOR`; thử trùng SĐT; gửi `X-User-Id: forged` | Thiếu trường `422 VALIDATION_ERROR`; trùng SĐT `409 PHONE_ALREADY_IN_USE`; hợp lệ `201`; Gateway chặn `/internal/**` (`401`/`403`/`404`) và ghi đè/từ chối `X-User-Id` giả; có `X-Trace-Id`; smoke tự động qua `infra/azure/smoke_production.py` | **PENDING LIVE** (`#93`) |
| **2. Place Proposal & Maps** | `AT-01`–`AT-04`, `AT-22`, `AT-41`–`AT-46`, `TC-N07` | `ACT-AUTHOR` gửi Proposal thiếu ảnh & tọa độ lỗi (`lat=91`) → kéo ghim tới `(10.7735, 106.6590)` → tạo `SHARE` + `REVIEW` (`FRIENDS`) gắn `placeProposalId` → `ACT-ADMIN` `POST /api/place-proposals/{id}/decision` (`APPROVE`, retry cùng `Idempotency-Key`, thử `REJECT`) → kiểm tra 1 Proposal khác bị `REJECT` → mở `/places/{id}` bằng `ACT-GUEST` có Google Maps key thật và bản tắt domain `maps.googleapis.com` | Tọa độ `(10.7735, 106.6590)`, 1 ảnh Café, category chính Café | Thiếu ảnh/tọa độ lỗi `422`; bài chờ ở `PENDING_PLACE` trả `404` với người khác; `APPROVE` lặp tạo đúng 1 `Place` và publish mỗi bài 1 lần; ngược quyết định `409 PROPOSAL_ALREADY_DECIDED`; `REJECT` → `DISCARDED` + thông báo MongoDB; `/places/{id}` không hỏi GPS, ghim đúng tọa độ, nút Chỉ đường đúng URL, tắt Maps vẫn hiện tên/địa chỉ/Review; `ACT-AUTHOR` sửa/xóa Place → `403` | **PENDING LIVE** (`BLK-01`, `#93`) |
| **3. Share/Review, Edit & Closure** | `AT-05`, `AT-14`–`AT-21`, `AT-23`, `AT-47`, `AT-49`, `TC-N06`, `TC-SH01`–`SH02` | Tạo `SHARE` (kiểm không cooldown khi tạo bài 2) & `REVIEW` (`A=4`) → sửa `REVIEW` lần 1 (`content`), lần 2 (`authorScore` + `attributes`), bắn 2 `PATCH` đồng thời khi còn 1 lượt (`F-6`), thử lần 3 → lặp tương tự cho `SHARE` (`TC-SH01`/`SH02`) → thử sửa bởi `ACT-STRANGER` → thử đổi `placeId`/`postType` → kiểm Place `TEMPORARILY_CLOSED` & `PERMANENTLY_CLOSED` | `F-6` (`expectedVersion`, 2 `Idempotency-Key`), `F-7` (`30×24h`) | `edit_count` tăng đúng `0→1→2`; đua đồng thời đúng 1 `200` + 1 `409`; lần 3 trả `409 REVIEW_EDIT_LIMIT_REACHED` / `SHARE_EDIT_LIMIT_REACHED`; `ACT-STRANGER` `403`; `TEMP_CLOSED` nhận `SHARE` & chặn `REVIEW` (`409 PLACE_CLOSED`); `PERM_CLOSED` chỉ đọc | **PENDING LIVE** (`#91`, `#93`) |
| **4. Rating & 12 Attributes + Filter** | `AT-10`–`AT-14`, `AT-24`–`AT-29`, `TC-N03`–`N05` | Chấm Community Rating theo `F-1` (`n=0`), `F-2` (`[5,3]` rồi đổi `5→3`), tự vote (`ACT-AUTHOR`), 2 REVIEW theo `F-3`/`F-4` rồi xóa `R2` → nhập thuộc tính Café theo `F-5` (`[5,4,2,3]`, thêm `5`, `[1,2,2,4]`) → mở rộng `+` & mặc định ≤5 Ưu/≤2 Nhược → lọc `GET /api/places?categoryId=...&minRating=4&attributeIds=...&amenityIds=...` | Fixtures `F-1`, `F-2`, `F-3`, `F-4`, `F-5` | Khớp chính xác `P=4, w=1`, `C=4, w≈2.585`, đổi vote giữ `n=2`, tự vote `403 SELF_RATING_NOT_ALLOWED`, xóa `R2` fallback `R=3.5` và giữ cooldown; `50%` ẩn, `60%` Ưu, `75%` âm Nhược; bộ lọc Phase 2 (`#80`) khớp `PlaceAttributeSummary` | **PENDING LIVE** (`#80` PR `#135`, `#91`, `#93`) |
| **5. Privacy, Media & Cross-Service Block** | `AT-06`–`AT-09`, `AT-30`, `AT-37`, `TC-N01`, `TC-N02` | So sánh response `GET /api/places/{id}/posts`, `GET /api/feed/me`, `GET /api/posts/author/{id}`, `GET /api/comments`, `GET /api/reactions/summary`, `GET /api/reactions/me`, `GET /api/notifications/me`, và `GET /api/media/{id}/content/...` giữa 5 actor (`GUEST`, `STRANGER` Follow-only, `FRIEND`, `FP-OWNER` đúng/sai Place) → đổi `FRIENDS→PUBLIC` rồi thử hạ `PUBLIC→FRIENDS` → `ACT-AUTHOR` block `ACT-BLOCKED` rồi kiểm tra mọi đường tương tác mới và dữ liệu cũ | `REVIEW FRIENDS` có ảnh thật trên MinIO/S3; quan hệ Follow/Friend/Block | Outsider chỉ thấy `author=null`, `permissions=false`, media `403/404` không lộ metadata, comment/react `403`, thông báo không lộ tác giả; hạ quyền `409 VISIBILITY_DOWNGRADE_NOT_ALLOWED`; Block chặn mọi tương tác mới (kể cả hủy Follow theo `TD-FE-02`), giữ nguyên lịch sử cũ | **PENDING LIVE** (`#88`, `#91`, `#93`, MinIO/MongoDB) |
| **6. Fanpage & Chat STOMP (Conditional P0)** | `AT-09`, `AT-31`–`AT-37`, `AT-48` | `ACT-FP-OWNER` nộp xác minh đủ ảnh không gian + menu (`BR-15`) → `ACT-ADMIN` duyệt 1:1 → nộp hồ sơ thứ 2 cùng Place (kiểm `CONFLICT 409`) → `ACT-FP-ADMIN` thử nâng `OWNER` (`403`) → Fanpage phản hồi `REVIEW FRIENDS` (`POST /api/reviews/{id}/fanpage-reply`), thử sửa/xóa `REVIEW` (`403`), thử tạo REVIEW bằng danh tính Fanpage (`403`) vs tài khoản cá nhân (thành công) → `ACT-STRANGER` & Fanpage thử mở DM trực tiếp (`403 CHAT_REQUEST_REQUIRED`) → gửi Chat request → Reject (0 conversation) → gửi lại → Accept → nhắn tin 2 chiều qua WebSocket STOMP `/ws/websocket` trên MongoDB thật → Block 2 chiều chặn gửi STOMP | JWT hợp lệ + thử thiếu JWT trên `/ws/websocket`; payload STOMP chuẩn; MongoDB thật (`RUN_NATIVE_MONGO_TESTS=true`) | Xác minh 1:1 chặt; không leo thang `OWNER`; phản hồi ẩn danh an toàn cho outsider; STOMP không rò rỉ frame giữa các user, chặn subscribe trái phép, lưu bền vững trên MongoDB, thu hồi quyền quản trị viên Fanpage lập tức, Block chặn 2 chiều mà giữ lịch sử | **PENDING LIVE** (`#83` PR `#136`, `#85` PR `#134`, `#87`, `#88`, `#93`, MongoDB thật) |
| **7. Admin Moderation, Search & Audit** | `AT-38`, `AT-39`, `AT-40` | `ACT-GUEST` tìm Place theo tên/địa chỉ và từ khóa chỉ có trong nội dung `REVIEW` → `ACT-STRANGER` report `REVIEW` hợp lệ (kiểm `R` giữ nguyên khi `PENDING`) → `ACT-ADMIN` xác nhận vi phạm gỡ bài (kiểm `R` fallback tức thì), khóa tạm 1 user test (kiểm không cấp lại refresh token `F05`) và đọc `AdminAuditLog` → đối chiếu đọc Post legacy sau Flyway `V1`–`V7` | Từ khóa tên, địa chỉ, nội dung REVIEW; report vi phạm thật | Search không lộ Place theo nội dung REVIEW; khi chờ report vẫn tính `R`, sau xác nhận gỡ & fallback `R` chuẩn; tài khoản bị khóa bị chặn refresh token; mọi hành động Admin có bản ghi audit log; non-Admin gọi API quản trị trả `403` | **PENDING LIVE** (`#88`, `#93`) |

### 3.3. Lệnh kiểm chứng tự động bắt buộc trước khi ký G5

```bash
# 1. Toàn bộ 15 module Maven trong pom.xml (common-lib + 3 infra + 11 domain services)
#    trên PostgreSQL 18.7 + MongoDB + MinIO thật (0 skipped — khớp .github/workflows/ci-cd.yml)
DB_HOST=127.0.0.1 \
DB_PORT=5432 \
DB_USER=postgres \
DB_PASSWORD=<pg-password> \
RUN_NATIVE_POSTGRES_TESTS=true \
POST_TEST_POSTGRES_URL=jdbc:postgresql://127.0.0.1:5432/post_migration_test \
POST_TEST_POSTGRES_USER=postgres \
POST_TEST_POSTGRES_PASSWORD=<pg-password> \
RUN_NATIVE_MONGO_TESTS=true \
NOTIFICATION_TEST_MONGO_URI=mongodb://127.0.0.1:27017/notification_test \
MEDIA_TEST_MINIO_URL=http://<minio-host>:9000 \
MEDIA_TEST_MINIO_ACCESS_KEY=<minio-access-key> \
MEDIA_TEST_MINIO_SECRET_KEY=<minio-secret-key> \
mvn -B clean install

# 2. Toàn bộ Next.js UI (lint + unit + typecheck + build + kiểm hợp đồng trình duyệt với local HTTP/STOMP fixture)
#    Lưu ý: tests/run_connected.py kiểm chứng hợp đồng browser trên local fixture, KHÔNG chạy trên backend Java thật
cd frontend-web && \
GATEWAY_UPSTREAM=http://127.0.0.1:3399 \
NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW=1 \
npm ci && npm run lint && npm run test:unit && npm run typecheck && \
GATEWAY_UPSTREAM=http://127.0.0.1:3399 \
NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW=1 \
npm run build && python tests/run_connected.py

# 3. Production/Staging smoke & ranh giới bảo mật Gateway trên backend thật (từ PR #137 — SE214-52)
SMOKE_EMAIL=<test-email> SMOKE_PASSWORD=<test-pass> \
python infra/azure/smoke_production.py --base-url https://<target-host> --output <receipt.json>
```

---

## 4. Bằng chứng bản build, CI Run đã xác minh và danh mục lỗi/nợ còn mở (AC3)

### 4.1. Bằng chứng CI đã xác minh trên GitHub Actions (thực tế)

| Mốc / Phạm vi | Commit SHA | GitHub Actions Run ID | Kết quả đã xác minh | Ghi chú trung thực |
| :--- | :---: | :--- | :--- | :--- |
| **Cổng G2 (`SE214-29`, `#36`)** | `9f553ba` | [`45610988559`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45610988559) | **PASS** — PG 18.7: `post-service` **379/379** (`G2GateAcceptancePostgresTest` 5/5); FE **326/326** unit + **11/11** Chrome E2E | `PostDiscardedMongoTest` 3 ca skipped; Azure staging tắt |
| **Sprint 2 / `SE214-75` (`#89`)** | `c03a327` | [`45973603107`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45973603107) | **PASS** — **965 PASS / 7 skipped** trên PG 18.7 (`post-service` **383/383**); FE **419/419** unit + **14/14** Chrome E2E | 6 ca MongoDB + 1 ca MinIO skipped |
| **Cổng G3 (`SE214-40`, PR `#132`)** | `854e9df` / `44d935a` *(merged `69d4122`)* | [`45986226703`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45986226703) · [`45987418741`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45987418741) | **PASS 3/3** — **1.070 PASS / 10 skipped** trên PG 18.7 (`post-service` **399/399**, `comment-service` **54/54**, `reaction-service` **41/41**, `feed-service` **32/32**, `media-service` **53 PASS / 1 skipped**, `fanpage-service` **89/89**, `chat-service` **66 PASS / 3 skipped**, `notification-service` **44 PASS / 6 skipped**, `moderation-service` **31/31**, `auth-service` **87/87**, `user-service` **96/96**, `api-gateway` **61/61**, `common-lib` **17/17**); FE **431/431** unit + **15/15** Chrome E2E | `#80` Phase 2 chưa merge (`TC-N04` `BLOCKED`) |
| **Cổng G4 (`SE214-47`, PR `#133`)** | `d700ddb` *(fix `2aa1d81`, `bf2a455`, merged `33a7e7f`)* | [`45992368739`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45992368739) | `Validate PR`: **PASS** · `Next.js UI`: **PASS** · `G4GatewayWebSocketSecurityTest`: **10/10** · `G4FanpageAcceptancePostgresTest`: **2/2** (`post-service` **401/401**) · `G4FanpageVerificationAndRolePostgresTest`: **3/3** (`fanpage-service` **92/92**) · `G4ChatWebSocketSecurityGuardTest`: **3/3** · `G4ChatStompLiveAcceptanceTest`: **2/3** (đã sửa lỗi echo/race tại `2aa1d81`/`bf2a455`, review 0 lỗi bởi `@BoyinGlasses`) | Re-run trên `2aa1d81`/`bf2a455`/`33a7e7f` bị chặn tại `steps=0` do quota Actions của org |

### 4.2. Danh mục 10 test tích hợp đang `skipped` trên CI (bắt buộc chạy lại trước G5)

| Module | Lớp kiểm thử | Số ca `skipped` | Hạ tầng yêu cầu | Biến môi trường kích hoạt |
| :--- | :--- | :---: | :--- | :--- |
| `media-service` | `LegacyPostMediaMigrationMinioTest` | 1 | MinIO / S3-compatible thật | `MEDIA_TEST_MINIO_URL`, `MEDIA_TEST_MINIO_ACCESS_KEY`, `MEDIA_TEST_MINIO_SECRET_KEY` |
| `notification-service` | `PostDiscardedMongoTest` | 3 | MongoDB thật | `NOTIFICATION_TEST_MONGO_URI` |
| `notification-service` | `NotificationOwnershipMongoTest` | 3 | MongoDB thật | `NOTIFICATION_TEST_MONGO_URI` |
| `chat-service` | `ChatRequestStompSmokeTest` | 3 | MongoDB thật | `RUN_NATIVE_MONGO_TESTS=true` |
| **Tổng cộng** | **4 lớp tích hợp hạ tầng ngoài** | **10** | **MinIO + MongoDB thật** | — |

### 4.3. Lỗi, khoảng trống dữ liệu/quyền riêng tư và nợ kỹ thuật đang theo dõi trước Sign-off G5

| Hạng mục | Phân loại | Nguồn / Issue | Rủi ro đối với dữ liệu & quyền riêng tư | Yêu cầu trước khi Sign-off G5 |
| :--- | :---: | :--- | :--- | :--- |
| **2 điểm mở PR `#74` (`SE214-37`)** | **P0 Privacy** | `docs/SE214-69` §3 | (i) `media-service` chưa nhận ngữ cảnh Fanpage cho ảnh/video của `REVIEW FRIENDS`; (ii) cần chốt rõ vai trò Fanpage (`OWNER`/`ADMIN`/`EDITOR`) được xem danh tính tác giả | Chốt với PO/TL và xử lý trong `#88` / `#91` |
| **`TD-FE-02` (`FriendshipService.block`)** | **P0 Privacy/Data** | `docs/TECH_DEBT.md` | Chưa tự động hủy quan hệ Follow hai chiều nguyên tử ở backend khi Block | Đưa vào `#91` (`SE214-50`) kiểm chứng lại với `AT-37` |
| **`TD-POST-04` (`summaryVersion`)** | **Data Integrity** | `docs/TECH_DEBT.md` | Xóa cứng `REVIEW` có thể làm token `summaryVersion` giảm | Rà soát & xử lý trong `#91` (`SE214-50`) |
| **`TD-POST-05` (Typed fields list API)** | **Contract FE/BE** | `docs/TECH_DEBT.md` | Một số API danh sách bài chưa trả đủ trường typed (`postType`, `version`, `placeId`) | Đối chiếu khi hoàn thiện `#80`/`#91`/`#92` |
| **`TD-POST-01` (phần còn lại `updateReview`/`updateShare`)** | **Reliability** | `docs/TECH_DEBT.md` | `updateReview`/`updateShare` còn gọi Feign trong `@Transactional` | Đánh giá nguy cơ giữ kết nối DB trong `#91` |
| **Hạn mức GitHub Actions tổ chức** | **CI Gate** | `Social-media-sharing-location` | Mọi workflow CI fail tức thì (`steps=0`) từ `27/11/2026 11:48 UTC` | Org owner mở lại spending limit hoặc cấu hình runner để xác nhận CI 3/3 xanh trên `main` |
| **VM Azure & Google Maps API key thật (`BLK-01`)** | **Infra / Maps** | `#93` (PR `#137`) | Chưa chạy được E2E live trên backend/DB thật và chưa kiểm Maps SDK với key thật (`AT-42`, `AT-45`, `AT-46`) | Khởi động VM Azure, cấp key Maps giới hạn domain/API (`NFR-13`) và chạy đủ 7 chặng E2E |

---

## 5. Bảng phê duyệt Cổng G5 (Sign-off)

> **Lưu ý:** Cổng G5 chỉ được ký **APPROVED** khi 100% mục ở §1.1 & §4.3 đã được giải quyết, 0 lỗi P0 về quyền riêng tư/toàn vẹn dữ liệu còn mở, và cột `G5 Live E2E` cho toàn bộ các ca P0 áp dụng (gồm cả phạm vi có điều kiện **Chat P0**) đều có bằng chứng chạy thật.

| Vai trò | Thành viên | Trách nhiệm ký duyệt G5 | Trạng thái | Ngày & Ghi chú |
| :--- | :--- | :--- | :---: | :--- |
| **Tester / QA (TV5)** | Tiến Sơn (`@Jandz01`) | Tổng hợp ma trận `AT-01`–`AT-50`, chạy E2E 7 chặng trên môi trường thật, lưu log/SHA | **HOLD_BLOCKED** | Đã khóa ma trận & kịch bản E2E tại `33a7e7f`; chờ `#81`, `#88`, `#91`, `#92`, `#93` |
| **Tech Lead** | Tú (`@NguyenAnhTuM10`) | Hoàn tất `#88` (`SE214-48`) & `#91` (`SE214-50`), xác nhận toàn vẹn dữ liệu & bảo mật | **PENDING** | Chờ hoàn tất `#88` & `#91` |
| **Frontend Lead** | Thiên Sơn (`@BoyinGlasses`) | Hoàn tất `#80` (PR `#135`), `#83` (PR `#136`), `#85` (PR `#134`) & `#92` (`SE214-51`) | **PENDING** | 3 PR `#134`–`#136` đang mở |
| **Product Owner** | Trường Sơn (`@robinson1712`) | Xác nhận phạm vi P0 (gồm trạng thái Chat P0) đủ điều kiện sang `REL` (`#94`, `#95`, `#96`) | **PENDING** | Chờ bằng chứng E2E G5 |

---

Tham chiếu Jira: https://edison001002019.atlassian.net/browse/SE214-49
