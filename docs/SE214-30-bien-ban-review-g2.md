# SE214-30 / GitHub #37 — Biên bản review code và hợp nhất nhánh G2

- **Jira:** https://edison001002019.atlassian.net/browse/SE214-30
- **GitHub Issue:** https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/37
- **Người phụ trách:** Tú (`NguyenAnhTuM10`, Tech Lead)
- **Ngày chốt:** 25/11/2026 (hạn Jira 27/11/2026)
- **Trạng thái:** Bản chuẩn bị. Chờ smoke live trên staging (`BLK-01`) trước khi đóng AC2.

## 1. Commit bàn giao cho G3

| Mục | Giá trị |
| --- | --- |
| Commit `origin/main` | `9f553bafda6d2c610ab55073a63b0f5e7e04d1f2` (`9f553ba`, PR #77) |
| CI/CD trên commit này | Run [`45610988559`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45610988559): `success`. `Publish backend release` run `45611933688`: `skipped` do chưa bật `STAGING_DEPLOY_ENABLED` |
| Migration | Flyway `V1`–`V6` trong `services/post-service/src/main/resources/db/migration` |
| Hợp đồng gốc | `docs/sprint-0/PB-02_OpenAPI.json` (v0.1.0, "SE214 G1") và `docs/sprint-0/PB-02_Ra_soat_API_Contract.md` |

## 2. AC1 — PR thuộc G2, CI và reviewer khác tác giả

| Jira | PR | Commit | Tác giả | Review hình thức trên GitHub | CI |
| --- | --- | --- | --- | --- | --- |
| SE214-22 | #22 | `f511d08` | Jandz01 | Tú: `APPROVED` (có `CHANGES_REQUESTED` trước đó) | Xanh |
| SE214-22 (UI) | #32 | `74a575a` | BoyinGlasses | Tú: `COMMENTED` | Xanh |
| SE214-24 | #55 | `c65ec7f` | BoyinGlasses | Jandz01: `APPROVED` | Xanh |
| SE214-25 | #52 | `6dd1944` | MHoang26ct | **Không có review hình thức**; Jandz01 phản biện qua comment (thiếu topic `post-discarded-events`), tác giả bổ sung rồi merge | Xanh |
| SE214-26 | #27 | `3e8733e` | MHoang26ct | Tú: `APPROVED` | Xanh |
| SE214-27 | #60 | `c0a8542` | BoyinGlasses | **Không có review hình thức**; Tú và Jandz01 review qua comment nhiều vòng, tác giả sửa theo (head cuối `1c7426c`) | Xanh |
| SE214-28 | #26 | `82d220d` | Jandz01 | Tú: `APPROVED` (có `CHANGES_REQUESTED` trước đó) | Xanh |
| SE214-29 | #77 | `9f553ba` | Jandz01 | BoyinGlasses: `COMMENTED` | Xanh |

Kết luận AC1: mọi PR G2 đều có CI xanh và ít nhất một người khác tác giả xem xét. Hai PR #52 và #60 chỉ có review dạng comment, không có approval trên GitHub. Nhóm cần xác nhận chấp nhận bằng chứng này hay bổ sung approval hồi tố (xem mục 5, rủi ro R1).

## 3. AC3 — Hợp đồng/API đã thống nhất cho G3

Đối chiếu `PB-02_OpenAPI.json` (v0.1.0) với controller của `post-service` tại `9f553ba`:

| Nhóm | Endpoint | Tình trạng |
| --- | --- | --- |
| Đã có trong OpenAPI và đã triển khai | `GET /api/places`, `GET /api/places/{id}`, `PATCH /api/places/{id}`, `GET /api/places/{id}/posts`, `GET /api/places/{id}/rating`, `POST /api/place-proposals`, `POST /api/place-proposals/{id}/decision`, `POST/GET/PUT/DELETE /api/posts`, `PATCH /api/posts/{id}/visibility`, `PATCH /api/shares/{id}`, `PATCH /api/reviews/{id}`, `PUT /api/reviews/{id}/community-rating`, `GET /api/reviews/{id}/rating-summary` | Bàn giao cho G3 theo hợp đồng này |
| Có trong OpenAPI, chưa triển khai | `GET /api/places/{id}/attributes` | Không tìm thấy mapping trong controller. Thuộc `#78` (SE214-33) |
| Đã triển khai, chưa có trong OpenAPI v0.1.0 | `GET /api/place-proposals`, `GET /api/place-proposals/{id}` (frontend và test G2 đang dùng), `POST /api/posts/{id}/share`, `GET /api/posts/author/*`, `GET /api/posts/search`, `PUT/DELETE /api/posts/{id}/pin` | Cần cập nhật OpenAPI hoặc ghi rõ là endpoint nội bộ trước khi G3 dùng |
| Nội bộ, không công khai | `/internal/posts/**` (`media-access`, `comment-access`, `comment-read-access`) | Chỉ service gọi nhau |

Quy ước đã thống nhất trong G2, đã có test trên PostgreSQL 18.7:

- Envelope `success/message/data/timestamp`; header `Idempotency-Key` bắt buộc cho quyết định Proposal, đổi payload cùng key trả `409 IDEMPOTENCY_KEY_REUSED`.
- Mã lỗi: `422 INVALID_PROPOSAL`, `422 INVALID_LOCATION`, `409 PROPOSAL_ALREADY_DECIDED`, `409 PLACE_CLOSED`, `409 VISIBILITY_DOWNGRADE_NOT_ALLOWED`, `409 USE_TYPED_PATCH`.
- Bài gắn Proposal đang chờ có `publishStatus=PENDING_PLACE`; người khác nhận `404`, tác giả thấy `OWNER_STATE`. Bị loại thì `DISCARDED` kèm sự kiện `POST_DISCARDED`.
- `GET /api/places/{id}`, `/rating`, `/posts` cho phép khách xem (optional-auth ở Gateway).

## 4. AC2 — Luồng Place → Proposal → SHARE/REVIEW trên backend thật

| Tầng | Kết quả | Bằng chứng |
| --- | --- | --- |
| PostgreSQL 18.7 trên CI | Đạt | `G2GateAcceptancePostgresTest` 5/5, `ProposalDecisionPostgresTest` 32/32, `PlaceLinkedPostPostgresTest`, `PostMigrationPostgresTest` 7/7 (Post legacy không vỡ), `post-service` 379/379, 0 skipped |
| Headless Chrome với fixture | Đạt | 11/11 nhóm, gồm `test_connected_g2_gate` |
| Staging Azure + Google Maps key thật | **Chưa chạy** | Host `doan1-165c7def.centralindia.cloudapp.azure.com` không phản hồi ngày 25/11; `STAGING_DEPLOY_ENABLED` chưa bật (`BLK-01`) |
| MongoDB thật | **Chưa chạy** | `PostDiscardedMongoTest` 3 ca skipped, thiếu `NOTIFICATION_TEST_MONGO_URI` |

Kết luận AC2: phần backend và Post legacy đã chứng minh trên PostgreSQL thật. Phần staging chưa đạt, nên không đóng AC2 cho đến khi chạy 5 bước smoke trong `docs/SE214-29-nghiem-thu.md`.

## 5. Lỗi và rủi ro còn mở

| Mã | Mô tả | Issue liên kết | Hướng xử lý |
| --- | --- | --- | --- |
| R1 | PR #52 và #60 không có approval hình thức trên GitHub | `#37` | Tech Lead xác nhận bằng chứng comment đủ, hoặc bổ sung approval hồi tố |
| R2 | OpenAPI v0.1.0 thiếu các endpoint đã triển khai (mục 3) | `#37`, `#78` | Cập nhật `PB-02_OpenAPI.json` hoặc ghi chú trước khi G3 dùng |
| R3 | Smoke live staging và Google Maps key thật chưa chạy | `#36`, `#34`, `#93` | Minh bật staging và cấp key |
| R4 | `PostDiscardedMongoTest` chưa chạy trên MongoDB thật | `#36` | Cấp Mongo test URI cho runner hoặc chạy trên staging |
| R5 | `media-service` chưa nhận ngữ cảnh Fanpage, Official Fanpage chưa tải được ảnh/video của REVIEW `FRIENDS` (`AT-30`) | `#91` | Theo dõi trong SE214-50 |
| R6 | Cần BA xác nhận vai trò Fanpage (`OWNER`/`ADMIN`/`EDITOR`) được xem danh tính tác giả REVIEW `FRIENDS` (`AT-09`) | `#88`, `#91` | PO/BA chốt tại Sprint Review |
| R7 | Nợ kỹ thuật `TD-POST-02`, `TD-POST-04`, `TD-POST-05` còn mở | `docs/TECH_DEBT.md` | Theo kế hoạch Sprint 3 |

## 6. Điều kiện đóng #37

- [x] AC1: bảng PR, CI, reviewer (mục 2), kèm R1 chờ xác nhận.
- [ ] AC2: chờ smoke live staging (R3, R4).
- [x] AC3: commit `9f553ba` và danh sách hợp đồng (mục 1, 3). R2 cần cập nhật OpenAPI.
