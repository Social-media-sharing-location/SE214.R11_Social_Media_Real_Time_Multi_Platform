# SE214-54 / GitHub #95 — Hoàn thiện SRS v1.4 và Tổng hợp kết quả kiểm thử (Cổng REL)

> **TRẠNG THÁI TÀI LIỆU: `DRAFT v0.9` — CHƯA PHÊ DUYỆT (`HOLD_BLOCKED` — KHÔNG PHẢI BẢN `APPROVED`)**
>
> Tài liệu này được biên soạn dưới dạng **bản nháp tổng hợp tiền phát hành (`DRAFT`)** tại baseline `origin/main` (`33a7e7f`) để chuẩn bị hồ sơ nghiệm thu Cổng `REL` theo AC1–AC3 của Issue `#95` (`SE214-54`).
> **Tuyệt đối không coi đây là bản SRS `APPROVED` hoặc kết luận `PASS` phát hành** cho tới khi:
> 1. Các phụ thuộc trực tiếp **`#90` (`SE214-49` — PR `#138`)** và **`#93` (`SE214-52` — PR `#137`)** cùng chuỗi phụ thuộc ngược dòng (`#80`, `#81`, `#83`, `#85`, `#87`, `#88`, `#91`, `#92`) hoàn tất và chạy đủ kiểm thử E2E thật.
> 2. **PO (`@robinson1712`)**, **Tech Lead (`@NguyenAnhTuM10`)** và đầu mối rà soát BA/nghiệp vụ xác nhận phê duyệt chính thức trên GitHub/Jira theo đúng AC3.

---

## 1. Thông tin hồ sơ và phân công thực tế (AC3)

| Mục | Giá trị |
| :--- | :--- |
| **Jira / GitHub Issue** | [SE214-54](https://edison001002019.atlassian.net/browse/SE214-54) · GitHub Issue `#95` (`Refs #95`, giữ **OPEN**) |
| **Cổng / Sprint** | Cổng **REL** · Sprint 3 (`30/11–07/12/2026`) · Phạm vi **P0** · Ưu tiên `High` |
| **Phụ thuộc trực tiếp** | `#90` (`SE214-49` — **OPEN**, PR `#138`) · `#93` (`SE214-52` — **OPEN**, PR `#137`) |
| **Phiên bản tài liệu** | `DRAFT v0.9` (đồng bộ mốc `28/11/2026`, chưa qua vòng ký duyệt PO/BA/TL) |
| **Người biên soạn bản nháp** | Tiến Sơn (`@Jandz01` — PM/QA điều phối tổng hợp bằng chứng; không thay mặt ký duyệt PO/BA/TL) |
| **Reviewer PR & Phê duyệt** | Tech Lead: Tú (`@NguyenAnhTuM10`) · Reviewer phụ: Thiên Sơn (`@BoyinGlasses`) · Product Owner: Nguyễn Hữu Trường Sơn (`@robinson1712`) |
| **Baseline mã nguồn `origin/main`** | Commit [`33a7e7f`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/commit/33a7e7f) *(11 domain microservices + `api-gateway`, `config-server`, `eureka-server`, `common-lib`, Flyway `V1`–`V7`, `frontend-web` Next.js 16)* |
| **Tài liệu nguồn trong repo** | `docs/sprint-0/PB-08_SRS_v1.4_Ban_sach.docx`, `docs/sprint-0/PB-61_Ma_tran_truy_vet_v1.4_Ban_sach.docx`, `docs/sprint-0/PB-62_Checklist_AC_Test_Cases_v1.4_Ban_sach.docx`, `docs/sprint-0/PB-01_Kien_truc_D06.md`, `docs/sprint-0/PB-02_OpenAPI.json`, `docs/SE214-29-nghiem-thu.md`, `docs/SE214-40-nghiem-thu.md`, `docs/SE214-47-nghiem-thu.md`, `docs/TECH_DEBT.md` |

---

## 2. Đối chiếu chốt phạm vi SRS v1.4 — Phân tách `CHỐT P0` với `P1` và Đề xuất chưa thông qua (AC1)

### 2.1. Tổng quan danh mục SRS v1.4 đã chốt phạm vi MVP

- **23 Yêu cầu chức năng (`FR-01`–`FR-23`):** Toàn bộ 23 FR có lõi **P0 MVP**; trong đó 5 FR có phần mở rộng tách riêng sang **P1** (`FR-03` Save UI, `FR-04` RELOCATED nâng cao, `FR-07` bộ lọc giá/khu vực, `FR-17` tranh chấp Fanpage nâng cao, `FR-21` gộp/chuyển địa chỉ Place).
- **45 Quy tắc nghiệp vụ (`BR-01`–`BR-45`):** Gồm **40 BR thuộc P0 MVP** và **5 BR thuộc P1** (`BR-13`, `BR-19`, `BR-36`, `BR-38`, `BR-39`).
- **7 Quyết định kiến trúc & nghiệp vụ (`D-01`–`D-07`):** Tất cả đã chốt trong SRS v1.4 và đối chiếu trực tiếp với triển khai thực tế tại `origin/main` `33a7e7f`.
- **8 Nhóm Use Case (`UC-SOC`, `UC-PLC`, `UC-PST`, `UC-RAT`, `UC-ATT`, `UC-FAN`, `UC-CHT`, `UC-ADM`)** và **50 Test Case chấp nhận chính thức (`AT-01`–`AT-50`)** + **9 Test Case bổ trợ Jira (`TC-N01`–`TC-N07`, `TC-SH01`, `TC-SH02`)** (lưu ý: `AT-50` được bổ sung ở bản SRS v1.4 rev `M-05`, còn 9 TC bổ trợ phủ các điểm `M-11`–`M-14` & `BR-45` trên Jira mà không đổi số lượng 50 AT chính thức).
- **10 điểm chỉnh sửa SRS (`M-01`–`M-10`)** đã xử lý xong ở baseline `19/11/2026` (`SE214-18`); **4 khoảng trống truy vết (`M-11`–`M-14`)** đã bao phủ bằng `TC-N01`–`TC-N07` và AC Jira (`SE214-72`).

---

### 2.2. Bảng đối chiếu 23 Functional Requirements (`FR-01`–`FR-23`) với triển khai thực tế (`33a7e7f`)

| Mã FR | Tên yêu cầu (SRS v1.4) | Nhóm UC | Phân loại phạm vi | Đối chiếu thực tế trên `origin/main` (`33a7e7f`) |
| :--- | :--- | :--- | :--- | :--- |
| **FR-01** | Đăng ký (email + SĐT), đăng nhập, refresh token, quên mật khẩu OTP | `UC-SOC-01` | **CHỐT P0** | `auth-service` (87/87 PASS CI), `RegisterPhonePostgresTest`, `PasswordResetPostgresTest`, `AuthServiceTest`, `TD-AUTH-02` & `TD-FE-01` đã xử lý |
| **FR-02** | Hồ sơ cá nhân, kết bạn hai chiều, Follow/Unfollow | `UC-SOC-02–04` | **CHỐT P0** | `user-service` (96/96 PASS CI), `UserProfileServiceTest`, `FriendshipServiceTest`, `FollowServiceTest`; còn `TD-FE-02` (hủy Follow khi Block) |
| **FR-03** | Feed theo quyền, Reaction, Comment, Notification | `UC-SOC-05–08` | **CHỐT P0** *(riêng `UC-SOC-08` Save UI là **P1**)* | `feed-service` (32/32), `comment-service` (54/54), `reaction-service` (41/41), `notification-service` (44 PASS / 6 skipped MongoDB); Save UI `SE214-76` thuộc P1 |
| **FR-04** | Thực thể Place, 3 lĩnh vực MVP, chi nhánh độc lập | `UC-PLC-01–07` | **CHỐT P0** *(chuyển địa chỉ `RELOCATED` nâng cao là **P1**)* | `post-service` Flyway `V2`–`V3`, 3 category Café / Restaurant-Food / Fashion Store, `PlaceDetail` UI |
| **FR-05** | Đề xuất Place mới có ảnh, tên, địa chỉ/tọa độ, category chính | `UC-PLC-03/05` | **CHỐT P0** | `ProposalController`, `ProposalPostgresTest`, UI `/proposals` & `test_connected_proposals.py` |
| **FR-06** | Bài viết chờ `PENDING_PLACE` và cơ chế Admin approve/reject idempotent | `UC-PLC-04/05` | **CHỐT P0** | Flyway `V5__proposal_decision_jobs.sql`, `ProposalDecisionPostgresTest`, `G2GateAcceptancePostgresTest` |
| **FR-07** | Tìm kiếm Place theo tên/địa chỉ và bộ lọc P0 | `UC-PLC-01`, `UC-ATT-06` | **CHỐT P0** *(lọc giá/khu vực `SE214-77` là **P1**)* | Search tên/địa chỉ (`PlaceSearchPostgresTest` 24/24) & Filter Phase 1 (`PR #125`) đã trên `main`; Filter Phase 2 (`attributeIds`/`amenityIds`) đang mở **PR `#135`** (`#80`) |
| **FR-08** | Hai loại bài bất biến `SHARE` (không sao, tối đa 2 lượt sửa) và `REVIEW` (có sao 1–5) | `UC-PST-01/02`, `UC-PST-08` | **CHỐT P0** | `PlaceLinkedPostPostgresTest`, `ShareEditLimitTest`, `post-typed-edit.test.mjs` |
| **FR-09** | Quyền riêng tư `PUBLIC`/`FRIENDS`, `REVIEW FRIENDS` ẩn danh cho outsider tại Place, bảo vệ Media | `UC-PST-03–05` | **CHỐT P0** | Xuyên 5 service (`G3GateAcceptancePostgresTest`, `G3Comment*`, `G3Reaction*`, `G3Feed*`, `G3Media*`); còn 2 điểm mở PR `#74` (media ngữ cảnh Fanpage & vai trò Fanpage) |
| **FR-10** | Chỉnh sửa `REVIEW` tối đa 2 lượt chung cả vòng đời (`edit_count`), chống đua/retry | `UC-PST-06` | **CHỐT P0** | `PlaceLinkedPostPostgresTest`, `G3GateAcceptancePostgresTest.ac2_*` (đua `CountDownLatch` trên PG 18.7) |
| **FR-11** | Cooldown 30×24 giờ cho `REVIEW` mới cùng Place (xóa không reset; bài chờ vi phạm → `DISCARDED`) | `UC-RAT-06` | **CHỐT P0** | Bảng `review_creation_ledger`, `G2GateAcceptancePostgresTest.scenario3b_*`, `G3GateAcceptancePostgresTest.ac2_*` |
| **FR-12** | Community Rating (1 vote hiện hành/User/REVIEW, cấm tự vote, cấm danh tính Fanpage) | `UC-RAT-01/02` | **CHỐT P0** | `ReviewRatingPostgresTest`, `G3GateAcceptancePostgresTest.ac1_*` & `ac2_*`, `G4FanpageAcceptancePostgresTest` |
| **FR-13** | Tính điểm `P`, trọng số `w = 1 + log₂(1 + n)`, điểm `R` chỉ trên `REVIEW` hợp lệ mới nhất/tác giả + fallback | `UC-RAT-04/05` | **CHỐT P0** | Flyway `V6__review_rating_summary_version.sql`, `ReviewScoringTest`, `G3GateAcceptancePostgresTest.ac1_*`; còn `TD-POST-04` |
| **FR-14** | Đánh giá chuyên sâu tùy chọn (mặc định đóng, mở 1 gợi ý, thêm/bỏ từng thuộc tính, chỉ tác giả) | `UC-ATT-01/02` | **CHỐT P0** | Flyway `V6_1__seed_place_attributes.sql` (12 thuộc tính, 4/lĩnh vực), `deep-review-section.test.mjs`, PR `#128` (`d4955a2`) |
| **FR-15** | Tổng hợp thuộc tính 1 câu trả lời hiệu lực/tác giả/Place/Attribute, không lấn khi sửa bài cũ | `UC-ATT-03/04` | **CHỐT P0** | `PlaceAttributesPostgresTest`, `G3GateAcceptancePostgresTest.ac3_*` |
| **FR-16** | Phân loại Ưu/Nhược (`>50%`), mặc định ≤5 Ưu + ≤2 Nhược, nút `+` mở rộng 2 nhóm | `UC-ATT-04/05` | **CHỐT P0** | `PlaceAttributesAggregationTest`, `place-attributes-summary.test.mjs`, `test_connected_place_attributes.py` (PR `#124` `2564dfe`) |
| **FR-17** | Xác minh 1:1 Official Fanpage, phân quyền OWNER/Admin, hồ sơ tự khai báo | `UC-FAN-01–07` | **CHỐT P0** *(tranh chấp nâng cao `SE214-57` là **P1**)* | `fanpage-service` (92/92 PASS CI), `G4FanpageVerificationAndRolePostgresTest`; UI hoàn chỉnh đang mở **PR `#136`** (`#83`) |
| **FR-18** | Fanpage phản hồi `REVIEW` đúng Place, không sửa/xóa `REVIEW` User, bảo vệ ẩn danh | `UC-FAN-04/05` | **CHỐT P0** | Flyway `V7__fanpage_review_replies.sql`, `G4FanpageAcceptancePostgresTest` (`post-service` 401/401); UI đang mở **PR `#136`** (`#83`) |
| **FR-19** | Nhắn tin real-time (Bạn bè DM; Stranger/Fanpage qua Chat request), Block 2 chiều | `UC-CHT-01–06` | **CHỐT P0 (Có điều kiện — `NFR-12`)** | Backend PR `#130` (`38af36b`) & test PR `#133` (`33a7e7f`) đã trên `main`; **CHƯA XÁC MINH LIVE** do chờ re-run CI (`2aa1d81`/`bf2a455`), MongoDB thật, UI **PR `#134`** (`#85`) & live smoke |
| **FR-20** | Admin kiểm duyệt báo cáo vi phạm, khóa tài khoản và nhật ký audit | `UC-ADM-01–03` | **CHỐT P0** | `moderation-service` (31/31 PASS CI sau PR `#129` `f162edc`), `ModerationAuditPostgresTest`, `AccountAdminPostgresTest` |
| **FR-21** | Trạng thái hoạt động Place (`ACTIVE`, `TEMPORARILY_CLOSED`, `PERMANENTLY_CLOSED`) | `UC-PLC-07` | **CHỐT P0** *(merge trùng & chuyển địa chỉ `UC-PLC-09/10`, `SE214-56` là **P1**)* | `PlaceClosureRulesTest`, `G3GateAcceptancePostgresTest`, `G4FanpageAcceptancePostgresTest` |
| **FR-22** | Tương thích Post legacy qua migration versioned & kiểm soát đồng thời/idempotency | `UC-PST-06`, `UC-RAT` | **CHỐT P0** | Flyway `V1`–`V7`, `PostMigrationPostgresTest` (7/7 PASS); diễn tập backup/restore Azure chờ `#93` |
| **FR-23** | Tích hợp Google Maps chọn ghim, hiển thị vị trí Place và nút Chỉ đường (`D-07`) | `UC-PLC-11–13` | **CHỐT P0** | Backend validate tọa độ + UI Maps fallback PASS trên Chrome E2E; **chờ xác minh với Google Maps API key thật** (`BLK-01` / `#93`) |

---

### 2.3. Phân tách rõ Business Rules (`BR-01`–`BR-45`) và Quyết định (`D-01`–`D-07`)

#### A. 40 Business Rules **CHỐT P0 MVP** (tất cả giữ nguyên nội dung SRS v1.4)

| Nhóm nghiệp vụ | Các mã BR thuộc **CHỐT P0 MVP** | Tình trạng trong SRS v1.4 & Mã nguồn |
| :--- | :--- | :--- |
| **Chấm điểm & Community Rating** | `BR-01`, `BR-02`, `BR-03`, `BR-05`, `BR-06`, `BR-07`, `BR-08` | **CHỐT P0** — đã cài đặt tại `post-service` & kiểm chứng trên PostgreSQL 18.7 (`SE214-31`, `SE214-40`) |
| **Cooldown & Chỉnh sửa REVIEW / SHARE** | `BR-04`, `BR-20`, `BR-21`, `BR-22`, `BR-27`, `BR-44`, `BR-45` | **CHỐT P0** — 30×24h chỉ cho REVIEW, 2 lượt sửa chung độc lập cho REVIEW (`BR-44`) & SHARE (`BR-45`) |
| **Place, Proposal, Loại bài & Đóng cửa** | `BR-12`, `BR-14`, `BR-24`, `BR-25`, `BR-26`, `BR-29`, `BR-30`, `BR-33`, `BR-34`, `BR-35`, `BR-37`, `BR-40` | **CHỐT P0** — 3 lĩnh vực MVP, Proposal bắt buộc ảnh, bài chờ `PENDING_PLACE` idempotent, `TEMP_CLOSED`/`PERM_CLOSED` |
| **Quyền riêng tư & Bảo vệ Media** | `BR-09` | **CHỐT P0** — `REVIEW FRIENDS` ẩn danh cho outsider tại Place, chỉ cho `FRIENDS→PUBLIC`, bảo vệ media (`NFR-02`) |
| **12 Thuộc tính & Phân loại Ưu/Nhược** | `BR-28`, `BR-31`, `BR-32`, `BR-41`, `BR-42`, `BR-43` | **CHỐT P0** — 12 thuộc tính (4/lĩnh vực), 1 đáp án hiệu lực/tác giả, ngưỡng chặt `>50%`, tách tiện ích Fanpage |
| **Fanpage & Kiểm duyệt** | `BR-10`, `BR-11`, `BR-15`, `BR-16`, `BR-17`, `BR-18`, `BR-23` | **CHỐT P0** — tối đa 1 Official Fanpage/Place, bằng chứng theo lĩnh vực, phản hồi đúng Place, report chờ vẫn tính `R` |

#### B. 7 Quyết định **CHỐT (`D-01`–`D-07`)**

| Mã | Nội dung quyết định đã chốt trong SRS v1.4 | Trạng thái đối chiếu thực tế (`33a7e7f`) |
| :---: | :--- | :--- |
| **D-01** | Tác giả không được tự chấm Community Rating trên `REVIEW` của chính mình (`403 SELF_RATING_NOT_ALLOWED`) | **CHỐT P0** — Đã cài đặt & PASS PG 18.7 (`AT-13`) |
| **D-02** | Mỗi `(Place, Author, Attribute)` chỉ lấy câu trả lời của `REVIEW` hợp lệ mới nhất; sửa bài cũ không lấn bài mới; fallback khi xóa | **CHỐT P0** — Đã cài đặt & PASS PG 18.7 (`AT-25`, `AT-26`) |
| **D-03** | Khi duyệt Place, `REVIEW` chờ vi phạm cooldown 30×24h chuyển thẳng `DISCARDED` kèm lý do & `retryAt` (không có `PENDING_CONFLICT`) | **CHỐT P0** — Đã cài đặt & PASS PG 18.7 (`AT-22`) |
| **D-04** | Khởi tạo đúng 12 thuộc tính (4/lĩnh vực MVP theo SRS §6.1: Café, Restaurant/Food, Fashion Store) | **CHỐT P0** — Đã seed tại `V6_1__seed_place_attributes.sql` (`TC-N03`) |
| **D-05** | Hiển thị mặc định tối đa 5 Ưu điểm và 2 Nhược điểm; nút `+` mở toàn bộ trong 2 nhóm, ẩn thuộc tính chưa phân loại | **CHỐT P0** — Đã cài đặt BE + FE & PASS CI (`AT-28`, `AT-29`) |
| **D-06** | `post-service` sở hữu Place, Proposal, Post, Review, Rating và Attribute trong cùng DB transaction; đồng bộ liên service qua outbox/event dedupe | **CHỐT P0** — Đã xác nhận qua `SE214-11/12/13` & Flyway `V1`–`V7` |
| **D-07** | Google Maps chỉ hỗ trợ bản đồ chọn ghim, hiển thị vị trí và mở URL Chỉ đường; không lấy dữ liệu Rating/Review Google, không tích hợp Google Places | **CHỐT P0** — Backend/UI chuẩn theo `D-07`; chờ kiểm live trên Google Maps API key thật (`BLK-01`) |

#### C. Hạng mục **P1 — Ngoài phạm vi nghiệm thu MVP P0** (7 issue & 5 BR)

| Ticket Jira / GitHub | Mã BR / SRS liên quan | Mô tả hạng mục P1 | Trạng thái hiện tại & Quy tắc tách phạm vi |
| :--- | :--- | :--- | :--- |
| `SE214-56` (`#99`) | `BR-36`, `BR-39` · `FR-21` | Gộp Place trùng và chuyển địa chỉ (`RELOCATED`) nâng cao | **OPEN (P1)** — Không nằm trong điều kiện nghiệm thu MVP P0 |
| `SE214-57` (`#100`) | `BR-38` · `FR-17` | Tranh chấp Fanpage và chuyển quyền chủ sở hữu nâng cao | **OPEN (P1)** — Không nằm trong điều kiện nghiệm thu MVP P0 |
| `SE214-58` (`#101`) | `BR-13` | Bài quảng bá, ưu đãi, sự kiện riêng của Fanpage | **OPEN (P1)** — Không tham gia điểm REVIEW; ngoài MVP P0 |
| `SE214-59` (`#102`) | SRS §2.2 | Dashboard quản trị nâng cao | **P1 — Ngoài MVP P0 · PENDING PO APPROVAL** — PR `#141` đã merge (`8b0ee98`); hoàn thiện thống nhất `ROLE_ADMIN`, phân trang & nhãn cửa sổ biểu đồ, kiểm thử đối soát dữ liệu gốc tại [`SE214-59-nghiem-thu.md`](SE214-59-nghiem-thu.md) |
| `SE214-66` (`#103`) | `BR-19` *(BR giữ trong SRS; triển khai P1)* | Thông báo cho tác giả REVIEW khi Fanpage xác minh tiếp quản Place | **OPEN (P1 — PR `#116` đang `Draft`)** — Giữ tách biệt khỏi cổng P0 |
| `SE214-76` (`#104`) | `FR-03` (`UC-SOC-08`) | Lưu bài viết (xác minh API Saved và bổ sung giao diện) | **OPEN trên GitHub (P1)** — PR `#122` đã merge tại `526a196` (ghi nhận `TD-REACTION-01`), nhưng vẫn **không là điều kiện nghiệm thu MVP P0** theo chốt `SE214-68` |
| `SE214-77` (`#105`) | `FR-07` | Bộ lọc giá và khu vực cho Place | **OPEN (P1)** — Không có trong MVP P0 |

#### D. Hạng mục **P2 & Đề xuất chưa được phê duyệt (KHÔNG đưa vào bản SRS chốt)**

| Hạng mục / Đề xuất | Nguồn phát sinh | Tình trạng phê duyệt | Xử lý trong bản SRS nháp này |
| :--- | :--- | :---: | :--- |
| **`TD-AUTH-01`:** Đổi mã lỗi `/confirm` OTP từ `429 RATE_LIMITED` sang `400` để chống dò tài khoản | Review PR `#23` (`docs/TECH_DEBT.md`) | **CHƯA ĐƯỢC PO/PM DUYỆT** | **Giữ nguyên baseline SRS/SE214-20 (`429 RATE_LIMITED` sau 5 lần sai)**; ghi rõ là đề xuất hoãn, không tự sửa contract |
| **Điểm mở PR `#74` (1):** Cho phép `media-service` nhận ngữ cảnh Official Fanpage để xem media `REVIEW FRIENDS` | Review PR `#74` (`docs/SE214-69` §3) | **CHỜ CHỐT PO/TL** | Ghi nhận là hạng mục kỹ thuật/bảo mật cần xác nhận tại `#88`/`#91`, chưa mở rộng quyền ngoài SRS |
| **Điểm mở PR `#74` (2):** Chốt rõ tập vai trò Fanpage (`OWNER`/`ADMIN`/`EDITOR`) được xem danh tính tác giả `REVIEW FRIENDS` | Review PR `#74` (`docs/SE214-69` §3) | **CHỜ XÁC NHẬN BA/PO** | Ghi nhận chờ xác nhận chính thức của PO/BA trước khi đổi từ `DRAFT` sang `APPROVED` |
| **Đồng bộ Google Places API, nhiều ghim bản đồ khám phá xung quanh, tuyến đường nội bộ** | SRS §2.2–§2.3 (`D-07`) | **NGOÀI MVP (P1/P2)** | Giữ loại trừ hoàn toàn khỏi MVP P0 theo `D-07` |

---

## 3. Tổng hợp kết quả kiểm thử `AT-01`–`AT-50` (AC2 — Không ghi `PASS` khi chưa chạy)

> **Nguyên tắc đối soát AC2:**
> - Bao phủ đủ **50 AT chính thức (`AT-01`–`AT-50`)** (gồm toàn bộ dải `AT-01`–`AT-49` của AC2 và `AT-50` từ SRS v1.4 rev) cùng **9 test case bổ trợ Jira (`TC-N01`–`TC-N07`, `TC-SH01`–`TC-SH02`)**.
> - Mỗi dòng ghi đủ **Actor**, **Đầu vào / Fixture**, **Build SHA & CI Run ID** tách bạch chính xác theo lịch sử GitHub Actions:
>   - `69d4122 · Run 45988271724`: Run CI xanh chạy trực tiếp trên merge commit `69d4122` của `main` *(tương ứng nhánh PR `#132` chạy xanh tại `854e9df · Run 45986226703`)*.
>   - `d700ddb · Run 45992368739`: Run CI trên nhánh PR `#133` (`SE214-47`), job tổng `Build and test = failure` do `G4ChatStompLiveAcceptanceTest.ac2_*` lỗi echo ở bước `AT-36`, trong khi các suite Fanpage/Post/Gateway/Guard đạt PASS; bản sửa `2aa1d81`/`bf2a455` đã merge vào `33a7e7f` nhưng Run `46121711546` trên `33a7e7f` fail tại `steps=0` do hết quota Actions tổ chức nên chờ re-run.
> - Tách rõ **Kết quả CI tự động** và **Kết quả Cổng Phát hành (`REL`)** cùng **Bug / Blocker còn mở**. **Mọi ca chưa chạy E2E trên môi trường tích hợp/production thật (`#90`, `#93`) đều được ghi trung thực là `BLOCKED` ở cột `Kết quả REL`** — tuyệt đối **không** tự nâng lên `PASS`.

### 3.1. Bảng tổng hợp số liệu

| Phạm vi | Tổng | CI tự động `PASS` | CI tự động `BLOCKED` | `FAIL` xác nhận | Kết quả `REL` (Live E2E) `PASS` | Kết quả `REL` (Live E2E) `BLOCKED` |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: |
| **50 AT chính thức (`AT-01`–`AT-50`)** | 50 | 48 | 2 (`AT-35`, `AT-36`) | 0 | **0** | **50** |
| **9 TC bổ trợ Jira (`TC-N01`–`N07`, `TC-SH01`–`SH02`)** | 9 | 7 | 2 (`TC-N02`, `TC-N04`) | 0 | **0** | **9** |
| **5 tiêu chí Demo SRS §1.1.6 (a)–(e)** | 5 | 4 *(CI unit/PG/Chrome)* | 1 *(e: Chat live)* | 0 | **0** | **5** *(chờ `#90`, `#93`, `#94`)* |

---

### 3.2. Bảng chi tiết tổng hợp 50 AT (`AT-01`–`AT-50`)

| AT | Actor | Đầu vào / Fixture chuẩn | Build SHA & CI Run đã xác minh | CI tự động | Kết quả `REL` (Live) | Bug / Blocker còn mở |
| :---: | :--- | :--- | :--- | :---: | :---: | :--- |
| **AT-01** | User | Proposal đủ tên/địa chỉ/category nhưng `0` ảnh | `9f553ba · Run 45610988559`; `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-02** | User, Stranger, Guest | `REVIEW` gắn Proposal `PENDING` | `9f553ba · Run 45610988559` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-03** | Admin | Approve Proposal có 2 Post chờ, retry cùng key, rồi gửi quyết định ngược | `9f553ba · Run 45610988559` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-04** | Admin, Author | Reject Proposal có Post chờ | `9f553ba · Run 45610988559` | **PASS** | **BLOCKED** | `PostDiscardedMongoTest` (3 ca) skipped thiếu MongoDB thật; chờ `#90` / `#93` |
| **AT-05** | User | SHARE có sao; REVIEW thiếu sao; REVIEW `A=4`; đổi `PostType` | `9f553ba · Run 45610988559`; `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-06** | Guest, Stranger | Đọc `REVIEW FRIENDS` tại Place; thử react/comment/rate | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ review bảo mật `#88` & E2E live `#90` / `#93` |
| **AT-07** | Stranger | Đọc Feed, Profile tác giả và Search đối với `REVIEW FRIENDS` | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ `#88` & E2E live `#90` / `#93` |
| **AT-08** | Follower (chưa kết bạn) | Mở `SHARE FRIENDS` & `REVIEW FRIENDS` qua Feed/Profile/Place | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ `#88` & E2E live `#90` / `#93` |
| **AT-09** | Fanpage X (đúng Place), Fanpage Y (sai Place) | Cùng đọc `REVIEW FRIENDS` tại Place X | `69d4122 · Run 45988271724`; `d700ddb · Run 45992368739` *(chờ re-run trên `33a7e7f`)* | **PASS** | **BLOCKED** | Chờ UI `#83` (PR `#136`), 2 điểm mở PR `#74`, `#88` & `#90` |
| **AT-10** | Author | Fixture `F-1` (`A=4, n=0`) | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-11** | Author, 2 Raters | Fixture `F-2` (`A=4`, votes `[5,3]`) | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-12** | Rater | Fixture `F-2`: đổi vote `5→3` | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-13** | Author | Tự gọi `PUT community-rating` trên REVIEW của mình | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-14** | Author X | Fixture `F-4` & `F-7`: xóa `R2` mới nhất rồi tạo REVIEW mới `<30×24h` | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Theo dõi `TD-POST-04` (`summaryVersion` hard-delete) trong `#91`; chờ `#90` |
| **AT-15** | Author | Tạo REVIEW hợp lệ lần đầu (`edit_count=0`) | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-16** | Author | `PATCH` chỉ đổi `content` khi `edit_count=0` | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-17** | Author | Một `PATCH` đổi đồng thời `authorScore` + `attributes` khi `edit_count=1` | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-18** | Author | `PATCH` sửa `authorScore` khi `edit_count=2` | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-19** | Author | Fixture `F-6`: 2 `PATCH` đồng thời khác key + retry cùng key | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Rà `TD-POST-01` (`updateReview` Feign) trong `#91`; chờ `#90` |
| **AT-20** | Author | `PATCH` đổi `placeId` / `postType` REVIEW đã publish | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-21** | User B (không phải tác giả) | `PATCH` REVIEW của User A | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ `#88` & E2E live `#90` |
| **AT-22** | Author X, Admin | REVIEW chờ Proposal vi phạm cooldown `30×24h` khi Admin duyệt | `9f553ba · Run 45610988559` | **PASS** | **BLOCKED** | `PostDiscardedMongoTest` (3 ca) skipped thiếu MongoDB thật; chờ `#90` |
| **AT-23** | User | Place `TEMPORARILY_CLOSED`: tạo `SHARE` và `REVIEW` | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-24** | Author X, Y, Admin | Fixture `F-3` & `F-4`: tính `R=4.25` rồi gỡ `R2` → `R=3.5` | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-25** | Author X | 2 REVIEW cùng Place cùng trả lời 1 thuộc tính (`5` cũ, `2` mới) | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-26** | Author X | Sửa `R_old` đổi thuộc tính thành `4` khi đã có `R_new=2` | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-27** | 4–5 Authors | Fixture `F-5`: `[5,4,2,3]` (50%), thêm `5` (60%), `[1,2,2,4]` (75% âm) | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Issue `#79` chưa bấm đóng (PR `#124` đã merge `2564dfe`); chờ `#90` |
| **AT-28** | Guest / User | Place có 7 Ưu, 3 Nhược, 2 chưa phân loại (`expanded=true`) | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-29** | Guest / User | Như `AT-28`, xem mặc định (`expanded=false`, ≤5 Ưu & ≤2 Nhược) | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-30** | Author, Outsider | Đổi `FRIENDS→PUBLIC`, `PUBLIC→FRIENDS`; outsider mở URL media `FRIENDS` | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | `LegacyPostMediaMigrationMinioTest` (1 ca) skipped thiếu MinIO; điểm mở media Fanpage (PR `#74`); `#88` & `#90` |
| **AT-31** | Fanpage Admin thường | Gọi API tự nâng vai trò lên `OWNER` | `d700ddb · Run 45992368739` *(chờ re-run trên `33a7e7f`)* | **PASS** | **BLOCKED** | Chờ UI `#83` (PR `#136`), `#88`, `#90` |
| **AT-32** | Admin, 2 Ứng viên Fanpage | Duyệt hồ sơ Fanpage thứ 2 cho Place đã có Official Fanpage | `d700ddb · Run 45992368739` *(chờ re-run trên `33a7e7f`)* | **PASS** | **BLOCKED** | Chờ UI `#83` (PR `#136`) & `#90` |
| **AT-33** | Fanpage Manager | Gọi API sửa/xóa `REVIEW` của User | `d700ddb · Run 45992368739` *(chờ re-run trên `33a7e7f`)* | **PASS** | **BLOCKED** | Chờ UI `#83` (PR `#136`), `#88`, `#90` |
| **AT-34** | Fanpage, Friend, Outsider | Fanpage phản hồi `REVIEW FRIENDS`; Friend & Outsider xem tại Place | `d700ddb · Run 45992368739` *(chờ re-run trên `33a7e7f`)* | **PASS** | **BLOCKED** | Chờ UI `#83` (PR `#136`), `#88`, `#90` |
| **AT-35** *(Chat P0)* | Stranger, Fanpage | Gửi chat request, thử nhắn trực tiếp & gọi thẳng API tạo Conversation trước Accept | `d700ddb · Run 45992368739` → sửa `2aa1d81` *(chờ re-run trên `33a7e7f`)* | **BLOCKED** *(chờ re-run CI)* | **BLOCKED** *(CHƯA XÁC MINH LIVE)* | Quota GitHub Actions org chặn re-run `33a7e7f` (Run `46121711546` fail ở `steps=0`); thiếu MongoDB thật (`ChatRequestStompSmokeTest` 3 ca); UI `#85` (PR `#134`); `#87`, `#88`, `#90`, `#93` |
| **AT-36** *(Chat P0)* | Recipient, Stranger | Accept vs Reject Chat request đang `PENDING` | `d700ddb · Run 45992368739` *(FAIL tại `ac2_*`)* → sửa `2aa1d81` *(chờ re-run trên `33a7e7f`; riêng `ChatWebSocketStompIntegrationTest` PASS tại `69d4122 · Run 45988271724`)* | **BLOCKED** *(chờ re-run CI `G4ChatStompLiveAcceptanceTest` sau `2aa1d81`)* | **BLOCKED** *(CHƯA XÁC MINH LIVE)* | Fail echo ở bước Accept → nhắn STOMP 2 chiều tại Run `45992368739`, đã sửa ở `2aa1d81` nhưng chờ re-run CI trên `33a7e7f`; thiếu MongoDB thật; UI `#85` (PR `#134`); `#87`, `#88`, `#90`, `#93` |
| **AT-37** *(Block & Chat)* | User A, User B | A block B sau khi đã có lịch sử; B thử comment/react/rate/chat/follow | `69d4122 · Run 45988271724`; `d700ddb · Run 45992368739` → sửa race `bf2a455` *(chờ re-run trên `33a7e7f`)* | **PASS** *(unit/PG; STOMP race fix `bf2a455` chờ re-run)* | **BLOCKED** *(CHƯA XÁC MINH LIVE)* | `TD-FE-02` (hủy Follow 2 chiều nguyên tử ở `user-service` cho `#91`); UI `#85` (PR `#134`); MongoDB thật; `#90` |
| **AT-38** | Guest / User | Tìm `"Sóc"`, `"Lê Lợi"`, `"yên tĩnh"` (từ khóa chỉ có trong REVIEW) | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Theo dõi p95 `TD-POST-02` trên seed lớn; chờ `#90` / `#93` |
| **AT-39** | Backend / User | Migration Flyway `V1`–`V7`, đọc Post legacy & tạo Post mới | `69d4122 · Run 45988271724`; `d700ddb · Run 45992368739` *(chờ re-run trên `33a7e7f`)* | **PASS** | **BLOCKED** | Chờ diễn tập backup/restore trên Azure VM (`#93`) |
| **AT-40** | Reporter, Admin | Report `REVIEW` (kiểm `R` khi chờ) → Admin xác nhận vi phạm gỡ bài & fallback `R` | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-41** | User | Chọn ghim và kéo sang vị trí cuối cùng khi tạo Proposal | `9f553ba · Run 45610988559` | **PASS** | **BLOCKED** | Chờ Google Maps JS API key thật (`BLK-01` / `#93`) |
| **AT-42** | Guest / User | Mở trang Place đã duyệt kiểm tra ghim read-only đúng tọa độ | `9f553ba · Run 45610988559` | **PASS** *(fixture)* | **BLOCKED** | Chờ Google Maps API key thật (`BLK-01` / `#93`) |
| **AT-43** | Guest / User | Bấm nút "Chỉ đường" cho tọa độ `(10.7735, 106.6590)` | `9f553ba · Run 45610988559` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-44** | User, Admin | Gửi tọa độ `lat=91`, `lng=181`, `NaN`, đảo `lat/lng` | `9f553ba · Run 45610988559` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-45** | Guest, User, Admin | Tắt/chặn Google Maps trên trang Place và form Proposal | `9f553ba · Run 45610988559` | **PASS** *(chặn mạng Chrome)* | **BLOCKED** | Chờ kiểm trên bản build có key Google Maps thật (`BLK-01` / `#93`) |
| **AT-46** | Guest | Mở trang Place khi chưa cấp quyền GPS | `9f553ba · Run 45610988559` | **PASS** | **BLOCKED** | Chờ kiểm live staging (`BLK-01` / `#93`) |
| **AT-47** | Author | Sửa `SHARE` lần 1, lần 2 (`content` + `media`), thử lần 3 | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-48** | Fanpage Manager M | REVIEW/vote bằng tài khoản cá nhân vs bằng danh tính Fanpage | `d700ddb · Run 45992368739` *(chờ re-run trên `33a7e7f`)* | **PASS** | **BLOCKED** | Chờ UI `#83` (PR `#136`), `#88`, `#90` |
| **AT-49** | Guest, User, Fanpage | Place `PERMANENTLY_CLOSED`: đọc lịch sử vs mọi hành động ghi mới | `69d4122 · Run 45988271724`; `d700ddb · Run 45992368739` *(chờ re-run trên `33a7e7f`)* | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |
| **AT-50** *(SRS v1.4 rev)* | Guest | Đăng ký thiếu SĐT, thiếu email, trùng SĐT active, đủ email+SĐT hợp lệ | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ E2E live `#90` / `#93` |

### 3.3. Tổng hợp 9 Test Case bổ trợ Jira (`TC-N01`–`TC-N07`, `TC-SH01`–`TC-SH02`)

| Mã TC | Phạm vi kiểm thử | Build SHA & Run ID | CI tự động | Kết quả `REL` (Live) | Blocker còn mở |
| :---: | :--- | :--- | :---: | :---: | :--- |
| **TC-N01** | Comment/Reaction của `REVIEW FRIENDS` không lộ danh tính cho outsider | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ `#88` & `#90` |
| **TC-N02** | Thông báo không lộ tác giả `REVIEW FRIENDS` và không lộ bài `PENDING_PLACE`/`DISCARDED` | `69d4122 · Run 45988271724` | **BLOCKED** | **BLOCKED** | 6 ca MongoDB (`PostDiscardedMongoTest`, `NotificationOwnershipMongoTest`) skipped trên CI |
| **TC-N03** | Mục đánh giá chuyên sâu mặc định đóng, mở 1 gợi ý, chỉ tác giả nhập | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ `#90` / `#93` |
| **TC-N04** | Lọc Place kết hợp `category` + `minRating` + tiện ích + thuộc tính Ưu | `69d4122 · Run 45988271724` | **BLOCKED** | **BLOCKED** | Phase 2 (`attributeIds`/`amenityIds`) đang mở tại **PR `#135`** (`#80`) |
| **TC-N05** | 1 User vote nhiều `REVIEW` khác tác giả tại cùng Place | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ `#90` / `#93` |
| **TC-N06** | Tạo nhiều `SHARE` liên tiếp không bị cooldown 30 ngày | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ `#90` / `#93` |
| **TC-N07** | Người đề xuất không có quyền sửa/xóa Place sau duyệt (`403`) | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ `#88` & `#90` |
| **TC-SH01** | Retry `PATCH /api/shares/{id}` cùng `Idempotency-Key` không tăng `edit_count` | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Chờ `#90` / `#93` |
| **TC-SH02** | 2 `PATCH /api/shares/{id}` đồng thời khi còn 1 lượt → đúng 1 `200` & 1 `409` | `69d4122 · Run 45988271724` | **PASS** | **BLOCKED** | Rà `TD-POST-01` trong `#91`; chờ `#90` |

---

## 4. Danh mục Issue P0, PR và Rủi ro còn mở trước khi chuyển sang `APPROVED`

| Hạng mục | Trạng thái (`28/11/2026`) | Người phụ trách | Tác động đến Cổng `REL` (`#95`) |
| :--- | :--- | :--- | :--- |
| **`#79` (`SE214-34`)** | **OPEN** *(PR `#124` đã merge `2564dfe`)* | Thiên Sơn (`@BoyinGlasses`) | Cần rà soát đóng issue gọn |
| **`#80` (`SE214-36`)** | **OPEN** *(Phase 2 — **PR `#135`**)* | Thiên Sơn (`@BoyinGlasses`) | Chặn `TC-N04` và đóng Cổng G3 (`#81`) |
| **`#81` (`SE214-40`)** | **OPEN** *(PR `#132` đã merge `69d4122`)* | Tiến Sơn (`@Jandz01`) | Chờ `#80` Phase 2 để chốt Cổng G3 |
| **`#83` (`SE214-43`)** | **OPEN** *(Phase 2 — **PR `#136`**)* | Thiên Sơn (`@BoyinGlasses`) | Chặn E2E UI Fanpage (`AT-09`, `AT-31`–`34`, `AT-48`) và `#87` |
| **`#85` (`SE214-45`)** | **OPEN** *(**PR `#134`**)* | Thiên Sơn (`@BoyinGlasses`) | Chặn E2E UI Chat (`AT-35`–`37`) và `#87` |
| **`#87` (`SE214-47`)** | **OPEN** *(PR `#133` đã merge `33a7e7f`)* | Tiến Sơn (`@Jandz01`) | Chờ `#83`, `#85`, re-run CI `33a7e7f` & MongoDB thật (`NFR-12`) |
| **`#88` (`SE214-48`)** | **OPEN** | Tú (`@NguyenAnhTuM10`) | Bắt buộc hoàn tất review bảo mật JWT/đa actor trước G5/REL |
| **`#90` (`SE214-49`)** | **OPEN** *(**PR `#138`**)* | Tiến Sơn (`@Jandz01`) | Phụ thuộc trực tiếp của `#95`; cần hoàn tất E2E 7 chặng thật |
| **`#91` (`SE214-50`)** | **OPEN** | Tú (`@NguyenAnhTuM10`) | Giải quyết 2 điểm mở PR `#74`, `TD-FE-02`, `TD-POST-04`, `TD-POST-05` & mọi bug P0 |
| **`#92` (`SE214-51`)** | **OPEN** *(PR `#108`, `#123` đã merge)* | Thiên Sơn (`@BoyinGlasses`) | Sửa bug UI phát sinh trong G5 |
| **`#93` (`SE214-52`)** | **OPEN** *(**PR `#137`**)* | Minh (`@BlueSilhouette26`) / Tiến Sơn hỗ trợ | Phụ thuộc trực tiếp của `#95`; cần bật VM Azure + Google Maps key thật + smoke `smoke_production.py` |
| **`#94` (`SE214-53`) & `#96` (`SE214-55`)** | **OPEN** *(PR `#119`, `#120` `HOLD_BLOCKED`)* | Trường Sơn (`@robinson1712`) | Kịch bản demo 5 tiêu chí §1.1.6 & tag `v1.0` chỉ chốt sau khi `#90`, `#93`, `#95` xanh |
| **Hạn mức GitHub Actions tổ chức** | **BLOCKED** (`27/11/2026 11:48 UTC`) | Org Owner | Cần khôi phục spending limit/quota để xác nhận CI 3/3 xanh trên `main` và PR `#134`–`#139` |

---

## 5. Rà soát & Phê duyệt tài liệu (AC3 — Trạng thái `DRAFT`)

> **Khẳng định theo AC3:** Bản tài liệu này hiện mang trạng thái **`DRAFT v0.9 — CHƯA PHÊ DUYỆT`**. Chỉ được đổi tiêu đề/nhãn sang **`FINAL / APPROVED v1.4`** sau khi toàn bộ 4 vai trò dưới đây xác nhận trực tiếp trên PR/Jira và có đủ kết quả E2E thật từ `#90` và `#93`.

| Vai trò | Thành viên | Phạm vi rà soát bắt buộc | Trạng thái phê duyệt | Ghi chú |
| :--- | :--- | :--- | :---: | :--- |
| **PM / QA (Biên soạn nháp)** | Tiến Sơn (`@Jandz01`) | Tổng hợp đối chiếu SRS v1.4, số liệu CI thật và danh sách blocker tại `33a7e7f` | **DRAFT COMPLETED** | Không kiêm nhiệm ký thay PO/BA/TL |
| **Product Owner (PO)** | Nguyễn Hữu Trường Sơn (`@robinson1712`) | Rà soát ranh giới `CHỐT P0` vs `P1`/đề xuất chưa duyệt (`TD-AUTH-01`, điểm mở PR `#74`), xác nhận trạng thái Chat P0 | **PENDING APPROVAL** | Chưa ký duyệt |
| **Tech Lead (TL)** | Tú (`@NguyenAnhTuM10`) | Xác nhận đối chiếu kiến trúc `D-06`, OpenAPI, bảo mật `#88`, fix P0 `#91` và bằng chứng CI/DB thật | **PENDING APPROVAL** | Chưa ký duyệt |
| **Frontend Lead** | Thiên Sơn (`@BoyinGlasses`) | Xác nhận đồng bộ UI `#80`, `#83`, `#85`, `#92` với SRS v1.4 và 5 tiêu chí demo §1.1.6 | **PENDING APPROVAL** | Chưa ký duyệt |

---

Tham chiếu Jira: https://edison001002019.atlassian.net/browse/SE214-54
