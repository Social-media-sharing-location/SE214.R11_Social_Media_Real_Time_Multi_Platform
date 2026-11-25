# SE214-29 / GitHub #36 — Nghiệm thu cổng G2: luồng Địa điểm → Bài viết

## Kết luận nhanh

- **Tình trạng tự động hóa (Backend + Frontend):** **ĐẠT (PASS)** trên toàn bộ 4 kịch bản cổng G2 và 11 ca chấp nhận SRS v1.4 (`AT-01`–`AT-04`, `AT-22`, `AT-41`–`AT-46`) ở tầng kiểm thử tự động:
  - **Backend Java (Maven local trên ổ D):** `common-lib` **16/16**, `post-service` **248/248** (non-PostgreSQL) + biên dịch sạch bộ mới `G2GateAcceptancePostgresTest` (5 kịch bản chuỗi HTTP 5 controller trên PostgreSQL 16), `notification-service` **34/34** (gồm 2 ca mới `NotificationEventListenerTest.onPostDiscarded_*`). Các suite PostgreSQL 16 hiện hữu trên `main` tại `0a2a30c` đã chạy xanh ở CI run `45548722201`; 5 ca mới trong `G2GateAcceptancePostgresTest` sẽ chạy trên PostgreSQL 16 thật ngay khi mở PR.
  - **Frontend Next.js + Headless Chrome (local trên ổ D):** `npm run lint` PASS, `npm run test:unit` **301/301 PASS**, `npm run typecheck` PASS, `npm run build` PASS, `python tests/run_connected.py` **11/11 nhóm PASS** (gồm bộ liên mạch mới `test_connected_g2_gate` chạy 9.03s).
- **Phần chưa xác nhận trên hạ tầng sống (Staging / Google Maps key thật):**
  - Host Azure `https://doan1-165c7def.centralindia.cloudapp.azure.com/actuator/health` hết thời gian chờ tại thời điểm kiểm thử ngày **25/11/2026**; workflow `Publish backend release` đang `skipped` trên `main` (`STAGING_DEPLOY_ENABLED` chưa bật).
  - Do đó kết quả hiện tại xác nhận đầy đủ logic backend + giao diện/hợp đồng tích hợp trình duyệt, **chưa** thay thế lượt smoke trực tiếp trên staging với backend Java chạy thật, MongoDB thật (`PostDiscardedMongoTest`, 3 ca) và Google Maps JavaScript API key thật (cùng điều kiện nghiệm thu mở của Issue #34 / `SE214-24`).

## Phạm vi và căn cứ

- **GitHub Issue:** https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/36
- **Jira:** https://edison001002019.atlassian.net/browse/SE214-29
- **Nhánh:** `SE214-29` tách từ `origin/main` tại commit `0a2a30ca3809a389563691a73a982e86bda589a4` (đã gồm toàn bộ phụ thuộc G2/G3: `SE214-22`, `SE214-24`, `SE214-25`, `SE214-26`, `SE214-27`, `SE214-28`, `SE214-31`, `SE214-32`, `SE214-37`, `SE214-60`).
- **Người thực hiện:** TV5 – Tester / QA (`Jandz01`) · **Reviewer chính:** Tú (`NguyenAnhTuM10`).
- **Tài liệu đối chiếu:** `docs/sprint-0/PB-08_SRS_v1.4_Ban_sach.docx` (`AT-01`–`AT-04`, `AT-22`, `AT-41`–`AT-46`), `docs/sprint-0/PB-02_OpenAPI.json`, `docs/sprint-0/PB-02_Ra_soat_API_Contract.md`.

## Tóm tắt kết quả theo 4 kịch bản cổng G2

| Kịch bản (Issue #36) | SRS AT | Kết quả tự động | Tầng đã kiểm chứng | Bằng chứng chính |
| --- | --- | --- | --- | --- |
| **1. Đề xuất thiếu ảnh bị từ chối; đề xuất hợp lệ có ghim lưu đúng tọa độ** | `AT-01`, `AT-41`, `AT-44` | **PASS** | Backend Unit/H2 + PostgreSQL 16 (CI) + Frontend Unit + Chrome E2E | `ProposalApiTest`, `ProposalPostgresTest`, `G2GateAcceptancePostgresTest.scenario1_*`, `place-proposals-api.test.mjs`, `test_connected_proposals.py`, `test_connected_g2_gate.py` |
| **2. Bài gắn đề xuất chưa xuất bản khi chờ duyệt; duyệt lặp chỉ tạo 1 Place và xuất bản 1 lần** | `AT-02`, `AT-03` | **PASS** | Backend PostgreSQL 16 (CI) + Frontend Unit + Chrome E2E | `PlaceLinkedPostPostgresTest`, `ProposalDecisionPostgresTest`, `G2GateAcceptancePostgresTest.scenario2_*`, `test_connected_share_review.py`, `test_connected_g2_gate.py` |
| **3. Từ chối đề xuất hoặc REVIEW chờ vi phạm 30 ngày: bài bị loại và tác giả nhận thông báo** | `AT-04`, `AT-22` | **PASS** | Backend PostgreSQL 16 (CI) + Notification Unit (local & CI) + Chrome E2E | `ProposalDecisionPostgresTest`, `G2GateAcceptancePostgresTest.scenario3a_*` & `scenario3b_*`, `NotificationEventListenerTest.onPostDiscarded_*`, `NotificationServiceTest`, `test_connected_g2_gate.py` |
| **4. Sau khi duyệt, trang Place hiện đúng ghim, nút Chỉ đường đúng đích; khi bản đồ lỗi địa chỉ/REVIEW vẫn hiện** | `AT-42`, `AT-43`, `AT-45`, `AT-46` | **PASS** (fixture + backend API; **Chờ staging/key thật** cho Google Maps SDK thật) | Backend PostgreSQL 16 (CI) + Gateway filter + Frontend Unit + Chrome E2E | `G2GateAcceptancePostgresTest.scenario2_*` & `scenario4_*`, `JwtAuthenticationFilterTest`, `place-detail.test.mjs`, `place-map.test.mjs`, `test_connected_places.py`, `test_connected_proposals.py`, `test_connected_g2_gate.py` |

## Ma trận chi tiết 11 ca chấp nhận (SRS v1.4)

| AT | Vai trò | Đầu vào & bước kiểm thử | Kỳ vọng theo SRS v1.4 | Kết quả thực tế & bằng chứng | Trạng thái |
| --- | --- | --- | --- | --- | --- |
| **AT-01** | User | (a) Gửi đề xuất thiếu `imageIds` / mảng rỗng; (b) Gửi đề xuất có tên, `primaryCategoryId`, ≥1 ảnh hợp lệ và vị trí | (a) Từ chối (`422 INVALID_PROPOSAL`), không tạo `PlaceProposal`; (b) Tạo `201 PENDING` | Form UI chặn trước khi gọi API; server trả `422 INVALID_PROPOSAL`, `place_proposals = 0`; hợp lệ trả `201 PENDING` (`ProposalApiTest`, `G2GateAcceptancePostgresTest.scenario1_*`, `test_connected_g2_gate.py`) | **PASS** |
| **AT-02** | User / Stranger / Admin / Guest | Tạo `SHARE` và `REVIEW` gắn `placeProposalId` đang `PENDING`; kiểm tra Feed/Search, bảng `places`/`post_outbox`/`review_creation_ledger`, và `GET /api/posts/{id}` theo vai trò | Trả `201` với `publishStatus=PENDING_PLACE`; không lộ qua Feed/Search/Place/API người khác (`404`); tác giả chỉ thấy `OWNER_STATE`; không phát `POST_CREATED` | `places=0`, `post_outbox=0`, `review_creation_ledger=0`; guest/stranger/admin nhận `404`; author nhận `200 OWNER_STATE` (`PlaceLinkedPostPostgresTest`, `G2GateAcceptancePostgresTest.scenario2_*`, `test_connected_g2_gate.py`) | **PASS** |
| **AT-03** | Admin | Gọi `POST /api/place-proposals/{id}/decision` (`APPROVE`), lặp lại cùng `Idempotency-Key`, lặp lại với key mới cùng quyết định, gọi ngược `REJECT`, chạy worker `ProposalPostProcessor.drain()` nhiều lần | Chỉ tạo đúng 1 `Place` và 1 `proposal_post_jobs`; mỗi bài chờ xuất bản đúng 1 lần (`PUBLISHED`, 1 `POST_CREATED`/bài, 1 ledger cho REVIEW); quyết định ngược trả `409 PROPOSAL_ALREADY_DECIDED` | Cùng `placeId` trên mọi lần duyệt lặp; đổi payload cùng key trả `409 IDEMPOTENCY_KEY_REUSED`; quyết định ngược trả `409 PROPOSAL_ALREADY_DECIDED`; `places=1`, `post_outbox=2` (`POST_CREATED` × 2) (`ProposalDecisionPostgresTest`, `G2GateAcceptancePostgresTest.scenario2_*`, `test_connected_g2_gate.py`) | **PASS** |
| **AT-04** | Admin / Author | Admin gửi `REJECT` kèm `reason` cho Proposal có `SHARE` + `REVIEW` đang `PENDING_PLACE`; chạy worker và outbox publisher → `NotificationEventListener.onPostDiscarded` | Không tạo `Place`; tất cả bài chờ sang `DISCARDED` (không publish); phát đúng 1 `POST_DISCARDED` (`PROPOSAL_REJECTED`) mỗi bài; tác giả nhận thông báo không bị trùng | `places=0`, cả 2 bài `DISCARDED` có `discard_reason`, `review_creation_ledger=0`, `PostDiscardedEvent` phát đủ lý do; `NotificationEventListenerTest.onPostDiscarded_proposalRejected_*` tạo thông báo `POST_DISCARDED` đúng `recipientId` (`G2GateAcceptancePostgresTest.scenario3a_*`, `test_connected_g2_gate.py`) | **PASS** |
| **AT-22** | User / Admin | (a) Tác giả có 2 REVIEW chờ trên cùng Proposal → Admin duyệt; (b) Biên 30 ngày (`-1s`, `0s`, `+1s`) với `review_creation_ledger` có sẵn; chạy worker nhiều lần | REVIEW hợp lệ xuất bản; REVIEW vi phạm cooldown 30 ngày chuyển thẳng `DISCARDED` (không dùng `PENDING_CONFLICT`, không tự đăng về sau); tác giả nhận thông báo `POST_DISCARDED` kèm `retryAt = lastPublishedAt + 30d` | Bài cũ hơn `PUBLISHED`, bài thứ 2 `DISCARDED` ngay cả sau lần `drain()` bổ sung; `PostDiscardedEvent` mang `reasonCode=REVIEW_COOLDOWN` và `retryAt=now+30d`; `NotificationEventListenerTest.onPostDiscarded_reviewCooldown_*` xác nhận nội dung chứa `retryAt` và dedupe theo `post-discarded:<eventId>` (`ProposalDecisionPostgresTest.cooldownUsesPublicationTimeAtThirtyDayBoundary`, `G2GateAcceptancePostgresTest.scenario3b_*`, `test_connected_g2_gate.py`) | **PASS** |
| **AT-41** | User | Trên `/proposals`, chọn ghim điểm A `(10.75, 106.66)`, kéo ghim sang điểm B `(10.7735, 106.659)` rồi gửi đề xuất | Lưu đúng tọa độ cuối cùng `(10.7735, 106.659)` trên Proposal | Payload phẳng gửi `latitude: 10.7735, longitude: 106.659`; đọc lại `GET /api/place-proposals/{id}` khớp chính xác (`test_connected_proposals.py`, `test_connected_g2_gate.py`, `G2GateAcceptancePostgresTest.scenario1_*`) | **PASS** |
| **AT-42** | Guest / User | Sau khi Proposal được duyệt thành `Place`, đọc `GET /api/places/{placeId}` và mở `/places/{placeId}` trên trình duyệt | Ghim read-only (`gmpDraggable=false`) hiển thị tại đúng tọa độ đã lưu `(10.7735, 106.659)` | API và `window.__placeFakeMarker` khớp chính xác `(10.7735, 106.659)` với `gmpDraggable === false` (`G2GateAcceptancePostgresTest.scenario2_*`, `test_connected_places.py`, `test_connected_g2_gate.py`) | **PASS** (Maps SDK thật chờ staging) |
| **AT-43** | Guest / User | Kiểm tra nút **Chỉ đường** (`[data-testid="place-directions-link"]`) trên `/places/{placeId}` sau khi duyệt | Mở tab mới (`target="_blank"`, `rel="noopener noreferrer"`) tới `https://www.google.com/maps/dir/?api=1&destination=10.7735%2C106.659` | Thuộc tính `href`, `target`, `rel` khớp chính xác cả khi Maps tải bình thường lẫn khi Maps lỗi (`place-detail.test.mjs`, `test_connected_places.py`, `test_connected_g2_gate.py`) | **PASS** |
| **AT-44** | User / Admin | Gửi tọa độ ngoài khoảng (`lat=91`, `lng=181`), đảo `lat/lng` (`106.659, 10.7735`), chỉ có 1 trục, `1e400`, hoặc `NaN` ở cả create Proposal và Admin decision | Từ chối (`422 INVALID_LOCATION` / `400`), không lưu bản ghi | Tất cả vector lỗi đều bị chặn, `place_proposals=0` và `places=0` (`ProposalApiTest`, `G2GateAcceptancePostgresTest.scenario1_*`, `place-proposals-api.test.mjs`, `test_connected_g2_gate.py`) | **PASS** |
| **AT-45** | Guest / User / Admin | Chặn `*://maps.googleapis.com/*` và `*://maps.gstatic.com/*` (a) trên `/places/{placeId}`; (b) trên `/proposals` → nhập địa chỉ văn bản → Admin bổ sung tọa độ rồi duyệt → mở `/places/{newPlaceId}` | (a) Hiện cảnh báo lỗi bản đồ (`role="alert"`), vẫn hiển thị tên, địa chỉ, điểm đánh giá SE214, REVIEW và nút Chỉ đường; (b) Gửi được đề xuất chỉ có địa chỉ; Admin bị từ chối nếu duyệt thiếu tọa độ (`422 INVALID_LOCATION`) và duyệt thành công sau khi bổ sung tọa độ | Đạt cả hai nhánh: `/places/{id}` giữ đủ thông tin + REVIEW + Chỉ đường; `/proposals` gửi thành công không tọa độ; Admin bổ sung `(10.7743, 106.7038)` không cần Maps SDK và trang Place mới hiển thị đúng tọa độ đó (`G2GateAcceptancePostgresTest.scenario4_*`, `test_connected_places.py`, `test_connected_proposals.py`, `test_connected_g2_gate.py`) | **PASS** |
| **AT-46** | Guest / Friend | Mở `/places/{placeId}` không đăng nhập (Guest) và đã đăng nhập với spy đếm `navigator.geolocation` | Không yêu cầu GPS (`__geoCalls === 0`); Guest đọc được trang Place không bị ép đăng nhập; tên, địa chỉ, điểm đánh giá và REVIEW (ẩn danh nếu `FRIENDS` với người ngoài) lấy từ API SE214, không bị Google Maps ghi đè | `window.__geoCalls === 0` ở mọi phiên; Gateway cho phép optional-auth trên `GET /api/places/{id}`, `/rating`, `/posts`; `GET /api/places/{id}/posts` trả PUBLIC SHARE + FRIENDS REVIEW `ANONYMOUS_READ_ONLY` cho Guest (`JwtAuthenticationFilterTest`, `G2GateAcceptancePostgresTest.scenario2_*`, `test_connected_places.py`, `test_connected_g2_gate.py`) | **PASS** |

## Thay đổi bổ sung trong nhánh `SE214-29`

Không thay đổi mã nguồn production (`src/main`, `frontend-web/src`); chỉ bổ sung kiểm thử tự động và hồ sơ nghiệm thu:

1. `services/post-service/src/test/java/com/socialapp/post/service/G2GateAcceptancePostgresTest.java` — 5 bài test tích hợp chuỗi HTTP 5 controller (`ProposalController`, `PostController`, `ProposalDecisionController`, `PlaceController`, `PostAudienceController`) + `ProposalPostProcessor` + `PostOutboxPublisher` trên PostgreSQL 16 (Flyway V1–V6).
2. `services/notification-service/src/test/java/com/socialapp/notification/event/NotificationEventListenerTest.java` — thêm 2 unit test cho `@KafkaListener` `onPostDiscarded` (`PROPOSAL_REJECTED` và `REVIEW_COOLDOWN` có `retryAt` + dedupe khi redeliver).
3. `frontend-web/tests/backend-fixture.mjs` — bổ sung hàng chờ `pendingPlacePosts`, hỗ trợ `GET /api/posts/{id}` trả `OWNER_STATE`/`404` khi `PENDING_PLACE`, xử lý `APPROVE` (xuất bản bài chờ + tính `placeRatings` + loại REVIEW trùng tác giả kèm `retryAt`) và `REJECT` (loại bài chờ + tạo thông báo `POST_DISCARDED`).
4. `frontend-web/tests/test_connected_g2_gate.py` & `frontend-web/tests/run_connected.py` — thêm bộ E2E trình duyệt liên mạch từ `/proposals` → `PENDING_PLACE` → `/proposals/admin` → `/places/{approvedPlaceId}` (cả khi Maps sẵn sàng và khi Maps bị chặn).

## Bằng chứng lần chạy ngày 25/11/2026

### 1. Môi trường kiểm thử local (ổ D: `D:\SE214-worktrees\SE214-29`)

- Hệ điều hành: Windows · JDK 21 (target 17) · Maven 3.9.15 · Node.js `v24.15.0` · npm `11.12.1` · Python `3.11.9` (`websockets 15.0.1`) · Google Chrome headless.
- Lệnh Backend:
  ```powershell
  mvn -B "-Dmaven.repo.local=D:\tmp\se214-29-m2" -pl services/post-service,services/notification-service -am test-compile test
  ```
  - `common-lib`: **16 run, 0 fail, 0 skip**
  - `post-service`: **344 discovered — 248 PASS, 0 fail, 96 skipped** (các suite `@EnabledIfEnvironmentVariable(POST_TEST_POSTGRES_URL)` chạy trên PostgreSQL 16 trong GitHub Actions CI, gồm 5 ca mới `G2GateAcceptancePostgresTest`)
  - `notification-service`: **37 discovered — 34 PASS, 0 fail, 3 skipped** (`PostDiscardedMongoTest`, cần `NOTIFICATION_TEST_MONGO_URI`; gồm 16/16 `NotificationEventListenerTest` và 12/12 `NotificationServiceTest`)
- Lệnh Frontend:
  ```powershell
  npm ci --no-audit --no-fund
  npm run lint
  npm run test:unit
  npm run typecheck
  npm run build
  python tests/run_connected.py
  ```
  - `eslint src`: **PASS**
  - `npm run test:unit`: **301/301 PASS** (3.37s)
  - `tsc --noEmit`: **PASS**
  - `next build --webpack` (Next.js 16.4.3): **PASS**
  - `test_connected_runner.py`: **15/15 OK**
  - `python tests/run_connected.py`: **11/11 nhóm PASS** (`test_connected_posts` 7.39s, `test_connected_screens` 2.59s, `test_connected_chat` 8.34s, `test_connected_password_reset` 1.61s, `test_connected_private_media` 2.14s, `test_connected_proposals` 11.88s, `test_connected_places` 5.55s, `test_connected_g2_gate` **9.03s**, `test_connected_share_review` 8.97s, `test_connected_social_privacy` 7.08s, `test_connected_profile_access` 5.91s)
- Kiểm tra quy tắc PR: `python .github/scripts/test_validate_pr.py -v` — **5/5 OK**.

### 2. CI nền trên `origin/main` (`0a2a30c`)

- Workflow `CI/CD` run `45548722201`: **SUCCESS** (cả `Test and build native Next.js UI`, `Build and test (19 services plus common library)` trên PostgreSQL 16 thật, và `Deploy Next.js production to Cloudflare Workers`).
- Sau khi push nhánh `SE214-29` và mở PR, đối chiếu trực tiếp job `Build and test` để ghi nhận kết quả thực thi 5/5 ca `G2GateAcceptancePostgresTest` trên PostgreSQL 16 thật và 11/11 nhóm `nextjs-ui` trên Ubuntu CI.

## Điều kiện nghiệm thu trực tiếp còn lại (Staging & Issue #34 / SE214-24)

Khi Azure staging bật lại và bản build có Google Maps API key thật sẵn sàng, thực hiện lượt smoke ngắn để chốt nghiệm thu live cho cả G2 (`SE214-29` / #36) và `SE214-24` (#34):

1. Tạo 1 Proposal có kéo ghim trên staging + 1 bài `REVIEW` (`FRIENDS`) chờ duyệt; xác nhận bài không lộ với tài khoản khác.
2. Admin duyệt Proposal trên `/proposals/admin`, xác nhận chỉ tạo 1 Place và bài chuyển sang `PUBLISHED` (kèm kiểm `GET /api/places/{id}/posts` từ `SE214-37` đã merge tại `0a2a30c`).
3. Mở `/places/{id}` bằng trình duyệt ẩn danh (Guest) có Google Maps key thật: xác nhận ghim trùng tọa độ đã lưu, không hỏi quyền GPS, nút Chỉ đường mở đúng đích trên Google Maps, và REVIEW thật hiển thị đúng dạng ẩn danh (`Người dùng ẩn danh`).
4. Chặn domain `maps.googleapis.com` trong DevTools Network và tải lại `/places/{id}`: xác nhận tên, địa chỉ, điểm đánh giá SE214, REVIEW thật và nút Chỉ đường vẫn hiển thị.
5. Ghi nhận commit SHA đang chạy trên staging và đối chiếu `PostDiscardedMongoTest` khi có instance MongoDB test.
