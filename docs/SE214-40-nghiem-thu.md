# SE214-40 / GitHub #81 — Kiểm thử nghiệm thu cổng G3: Chấm điểm, Thuộc tính và Quyền riêng tư

## Kết luận nhanh

- **Phạm vi nghiệm thu đã thực thi (AC1–AC3, không đổi mã nguồn production):** Toàn bộ kịch bản kiểm thử tự động cho **Chấm điểm (`AT-10`–`AT-14`, `AT-24`)**, **Cooldown 30 ngày / giới hạn 2 lượt sửa / sửa đồng thời & self-vote (`AT-12`–`AT-22`)**, **12 thuộc tính & Ưu/Nhược điểm (`AT-25`–`AT-29`)**, **ma trận quyền riêng tư xuyên dịch vụ (`AT-06`–`AT-09`, `AT-30`, `AT-37`)**, và **bộ lọc Place Giai đoạn 1 (`#80` / PR `#125`: `q`, `categoryId`, `minRating`)** được kiểm chứng trên **PostgreSQL thật trong GitHub Actions CI** tại baseline `origin/main` `2564dfe6`.
- **Phần đang bị chặn (chưa đóng Issue `#81`, giữ `Refs #81`):**
  - **#80 (`SE214-36`) Giai đoạn 2 (`attributeIds` / `amenityIds`)** vẫn đang mở (chờ `#82` / PR `#131` cho tiện ích Fanpage tự khai và nhánh bộ lọc thuộc tính/tiện ích) — hiện `GET /api/places?attributeIds=...` và `amenityIds=...` trả `400` đúng hợp đồng tạm thời của `PlaceController.java:36-39`, nên ca lọc theo tiện ích/thuộc tính được ghi trung thực là **`BLOCKED`**.
  - **Smoke môi trường staging sống (Azure + Google Maps key thật + MongoDB thật):** chưa thay thế bởi kiểm thử tự động CI.

## Phạm vi và căn cứ

- **GitHub Issue:** https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/81 *(giữ mở qua `Refs #81` cho tới khi hoàn tất `#80` Giai đoạn 2)*
- **Jira:** https://edison001002019.atlassian.net/browse/SE214-40
- **Baseline `origin/main`:** `2564dfe6` (gồm `#36`/`#37` cổng G2 đã đóng, `#38` `SE214-31`, `#41` `SE214-37`, `#78` `SE214-33` PR `#128`, `#79` `SE214-34` PR `#124`, `#80` Giai đoạn 1 PR `#125`, `#89` `SE214-75` PR `#113`, `#86` `SE214-46` PR `#129`).
- **Người thực hiện:** TV5 – Tester / QA (`Jandz01`) · **Reviewer chính:** Tú (`@NguyenAnhTuM10`) · **Reviewer phụ:** Thiên Sơn (`@BoyinGlasses`).
- **Tài liệu đối chiếu:** `docs/sprint-0/PB-08_SRS_v1.4_Ban_sach.docx`, `docs/sprint-0/PB-02_OpenAPI.json`, `docs/sprint-0/PB-01_Kien_truc_D06.md`.

## Tóm tắt kết quả theo Acceptance Criteria (Issue #81)

| AC | Nội dung tiêu chí | SRS AT | Kết quả kiểm chứng | Lớp kiểm thử bổ sung / đối soát |
| --- | --- | --- | --- | --- |
| **AC1** | Rating: `P = A` khi `n = 0`, `P = 0.5·A + 0.5·C` khi `n ≥ 1`, trọng số `w = 1 + log₂(1 + n)`, không làm tròn trung gian, REVIEW mới nhất/tác giả & fallback khi xóa | `AT-10`–`AT-14`, `AT-24` | **PASS** | `G3GateAcceptancePostgresTest.ac1_*`, `ReviewRatingPostgresTest` |
| **AC2** | Cooldown 30 ngày (giữ ledger kể cả khi xóa), giới hạn 2 lượt sửa REVIEW, no-op edit, sửa đồng thời/retry (`expectedVersion` & `Idempotency-Key`), Community Rating self-vote | `AT-12`–`AT-22` | **PASS** | `G3GateAcceptancePostgresTest.ac2_*`, `PlaceLinkedPostPostgresTest` |
| **AC3** | 12 thuộc tính chuẩn SRS §6.1, ngưỡng chặt `>50%`, không mặc định 3, fallback khi xóa, ma trận quyền FRIENDS/Block/API/Media/Feed/Comment/Reaction/Official Fanpage, `PERMANENTLY_CLOSED`, và bộ lọc Place | `AT-06`–`AT-09`, `AT-25`–`AT-30`, `AT-37` | **PASS** *(trừ lọc `attributeIds`/`amenityIds` của `#80` Giai đoạn 2: **BLOCKED**)* | `G3GateAcceptancePostgresTest.ac3_*`, `G3CommentPrivacyAcceptancePostgresTest`, `G3ReactionPrivacyAcceptancePostgresTest`, `G3FeedPrivacyAcceptanceTest`, `G3MediaPrivacyAcceptanceTest`, `PlaceAttributesPostgresTest` |

## Ma trận chi tiết các ca kiểm thử (Input / Vai trò / Kỳ vọng / Thực tế)

| Nhóm / AT | Vai trò | Đầu vào & kịch bản thực thi | Kỳ vọng theo SRS v1.4 | Kết quả thực tế | Trạng thái |
| --- | --- | --- | --- | --- | --- |
| **AT-10, AT-11** (Rating `n=0`, `n>0`, `log₂`, không làm tròn trung gian) | Author 1, Author 2, Rater 1–3 | (a) `A=5, n=0`; (b) vote `[2,3]` + Author 2 (`A=2, n=0`); (c) Rater 1 đổi `2→5`; (d) vote `[1,2,5]` (`C=8/3`, `P1=23/6`, `w1=3.0`) | (a) `P=5.0, w=1.0, C=null, R=5.0`; (b) `C=2.5, P1=3.75, R=3.2618, nReview=2`; (c) `n` giữ nguyên `2`, `R=3.8026`; (d) `R=3.375` chính xác | Khớp chính xác mọi giá trị số thực và `community_ratings` không đếm trùng (`G3GateAcceptancePostgresTest.ac1_ratingFormulaMatchesReferenceValuesAndUpdateKeepsRaterCount`) | **PASS** |
| **AT-13, AT-14, AT-24** (REVIEW mới nhất/tác giả & fallback khi xóa) | Author X, Rater 1–3 | `R1 (A=5)` lúc `t0`, `R2 (A=2, votes [1,1])` lúc `t0+35d` → xóa `R2` qua `PostService.deletePost` | Trước xóa: `nReview=1, R=1.5`; sau xóa: lập tức fallback về `R1` (`R=5.0, nReview=1`), phiếu `R2` bị loại, `R2` trả `404` | Đạt đủ cả `GET /api/places/{id}/rating`, `GET /api/posts/{R2}` (`404`), `PUT community-rating` (`404`) và giữ dòng `review_creation_ledger` (`ac1_onlyLatestReviewPerAuthorCountsAndDeleteFallsBackToPreviousReview`) | **PASS** |
| **AT-12, AT-22** (Cooldown 30 ngày kể cả sau khi xóa) | Author | Đăng `R1` tại `t0`; thử đăng `R2` tại `t0+30d-1s`; xóa `R1` rồi thử đăng lại trong 30 ngày; đăng `R2` tại đúng `t0+30d` | Trước 30 ngày (kể cả sau xóa `R1`) trả `409 REVIEW_COOLDOWN` kèm `retryAt`; đúng `+30d` trả `201` | Đạt 100% (`ac2_cooldown30DaysMaxTwoEditsConcurrentRetryAndCommunityRatingSelfVote`) | **PASS** |
| **AT-15–AT-18** (2 lượt sửa REVIEW, no-op, đồng thời & idempotency) | Author | Sửa lần 1 (`expectedVersion=1`), replay cùng `Idempotency-Key`, tái dùng key khác body, sửa no-op, gửi `expectedVersion` cũ, đua 2 luồng đồng thời (`CountDownLatch`) trên `expectedVersion=2`, thử sửa lần 3 | Lần 1 `editCount=1`; replay trả cache `200`; tái dùng key khác body `409 IDEMPOTENCY_KEY_REUSED`; no-op giữ nguyên `editCount=1`; stale `409 CONCURRENT_MODIFICATION`; đua 2 luồng chỉ 1 thắng (`200` & `409`, `edit_count=2`); lần 3 `409 REVIEW_EDIT_LIMIT_REACHED` | Đạt 100% trên PostgreSQL thật (`ac2_cooldown30DaysMaxTwoEditsConcurrentRetryAndCommunityRatingSelfVote`) | **PASS** |
| **AT-19–AT-21** (Community Rating self-vote & hợp lệ) | Author, Guest, Rater | Author tự chấm `R1`; Guest chấm không đăng nhập; Rater chấm `score=6`; replay và tái dùng `Idempotency-Key` | Author `403 SELF_RATING_NOT_ALLOWED`; Guest `401`; `score=6` `422 INVALID_REVIEW_SCORE`; replay `200`, tái dùng key khác điểm `409` | Đạt 100% (`ac2_*`) | **PASS** |
| **AT-25–AT-29** (12 thuộc tính, `>50%`, mới nhất/tác giả, fallback) | Authors `u1..u5`, Author X | Kiểm 12 thuộc tính seed 3 danh mục; `drink-quality=[5,4,2,3]` (50%) rồi thêm `5` (60%); `quiet-space=[1,2,2,4]` (75% âm); Author X đăng `R1/R2/R3` rồi xóa `R2` | 50% bị ẩn; 60% thành Ưu điểm (`positiveRatio`); 75% âm thành Nhược điểm (`negativeRatio`); thiếu câu trả lời không tự gán 3; xóa `R2` fallback ngay về `R1` trong cả API và `place_attribute_summary` | Đạt 100% (`ac3_twelveAttributesOver50ThresholdNoDoubleCountFallbackAndCap`) | **PASS** |
| **AT-06–AT-09, AT-30, AT-37** (Ma trận quyền FRIENDS, Block, Fanpage, Media, Feed, Comment, Reaction, `PERMANENTLY_CLOSED`) | Guest, Stranger, Follow-only, Blocked, Friend, Author, Fanpage P (đúng Place), Fanpage Q (sai Place), Admin | Kiểm toàn bộ endpoint: `GET /api/places/{id}/posts`, `GET /api/posts/{id}`, `GET /api/posts/author/{id}`, `PATCH /api/posts/{id}/visibility`, `/internal/posts/*`, `PUT community-rating`, `GET/POST /api/comments`, `PUT/GET /api/reactions`, `GET /api/feed/me`, `GET /api/media/{id}/content/*` | Guest/Stranger/Follow-only chỉ thấy `FRIENDS REVIEW` dạng `ANONYMOUS_READ_ONLY` không lộ `authorId`/`mediaUrls`, không tương tác; Blocked bị ẩn/chặn; Fanpage đúng Place thấy tác giả nhưng tắt tương tác; Fanpage sai Place `403`; Media trả `404` không đọc storage và thu hồi tức thì; `PERMANENTLY_CLOSED` giữ lịch sử đọc nhưng chặn ghi | Đạt 100% xuyên 5 service (`G3GateAcceptancePostgresTest.ac3_*`, `G3CommentPrivacyAcceptancePostgresTest`, `G3ReactionPrivacyAcceptancePostgresTest`, `G3FeedPrivacyAcceptanceTest`, `G3MediaPrivacyAcceptanceTest`) | **PASS** |
| **Bộ lọc Place (`#80`)** | Guest / User | (a) `GET /api/places?categoryId=cafe&minRating=3.5` (Phase 1); (b) `GET /api/places?attributeIds=...` & `amenityIds=...` (Phase 2) | (a) Trả Place hợp lệ (Phase 1); (b) Lọc theo thuộc tính/tiện ích đầy đủ khi `#80` Phase 2 hoàn tất | (a) **PASS**; (b) Hiện trả `400` đúng rào tạm thời do `#80` Phase 2 chưa merge | **BLOCKED** (Phase 2 `#80`) |

## Tệp bổ sung trong nhánh `SE214-40` (0% xung đột mã nguồn production)

1. `services/post-service/src/test/java/com/socialapp/post/service/G3GateAcceptancePostgresTest.java` — 5 bài test tích hợp cổng G3 trên PostgreSQL thật (Flyway `V1`–`V6_1` + Hibernate `validate`).
2. `services/comment-service/src/test/java/com/socialapp/comment/repository/G3CommentPrivacyAcceptancePostgresTest.java` — Ma trận quyền đọc/ghi bình luận trên PostgreSQL thật.
3. `services/reaction-service/src/test/java/com/socialapp/reaction/repository/G3ReactionPrivacyAcceptancePostgresTest.java` — Ma trận quyền đọc/ghi reaction trên PostgreSQL thật.
4. `services/feed-service/src/test/java/com/socialapp/feed/integration/G3FeedPrivacyAcceptanceTest.java` — Fanout & kiểm tra quyền lúc đọc trên Feed.
5. `services/media-service/src/test/java/com/socialapp/media/integration/G3MediaPrivacyAcceptanceTest.java` — Bảo vệ media riêng tư, header `private, no-store` và thu hồi quyền tức thì.
6. `docs/SE214-40-nghiem-thu.md` — Hồ sơ nghiệm thu cổng G3 (cập nhật kết quả CI thật ngay sau lượt chạy CI).

## Bằng chứng CI đã xác minh (PostgreSQL thật)

- **GitHub Actions CI — PR `#132` (nhánh `SE214-40`, head `854e9df` trên baseline `origin/main` `2564dfe6`) — Run [`45986226703`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45986226703):** **PASS 3/3 check bắt buộc** (`Deploy Next.js production to Cloudflare Workers` = `skipped`):
  - **`Validate PR workflow`** (`140462431697`, 7s): **PASS**.
  - **`Build and test (19 services plus common library)`** (`140462432147`, 4m48s trên `ubuntu-latest` + PostgreSQL native, **1.070 PASS / 0 fail / 0 error / 10 skipped** — gồm 1 ca MinIO và 9 ca MongoDB):
    - `com.socialapp.post.service.G3GateAcceptancePostgresTest`: **5/5 PASS, 0 skipped** (11.11 s trên PostgreSQL thật; toàn `post-service` **399/399 PASS, 0 skipped**).
    - `com.socialapp.comment.repository.G3CommentPrivacyAcceptancePostgresTest`: **1/1 PASS, 0 skipped** (5.32 s trên PostgreSQL thật; toàn `comment-service` **54/54 PASS**).
    - `com.socialapp.reaction.repository.G3ReactionPrivacyAcceptancePostgresTest`: **1/1 PASS, 0 skipped** (6.11 s trên PostgreSQL thật; toàn `reaction-service` **41/41 PASS**).
    - `com.socialapp.feed.integration.G3FeedPrivacyAcceptanceTest`: **1/1 PASS, 0 skipped** (1.26 s; toàn `feed-service` **32/32 PASS**).
    - `com.socialapp.media.integration.G3MediaPrivacyAcceptanceTest`: **1/1 PASS, 0 skipped** (1.29 s; toàn `media-service` **53 PASS / 1 skipped** MinIO).
    - Các module còn lại đều PASS: `common-lib` (**17/17**), `api-gateway` (**61/61**), `auth-service` (**87/87**), `user-service` (**96/96**), `fanpage-service` (**89/89**), `chat-service` (**66 PASS / 3 skipped**), `notification-service` (**44 PASS / 6 skipped**), `moderation-service` (**31/31**).
  - **`Test and build native Next.js UI`** (`140462431943`, 7m03s): **PASS** (`run.test.mjs` 1/1, `eslint`, `npm run test:unit` **431/431 PASS**, `typecheck`, `next build`, `test_chrome_startup.py` 8/8, và **15/15 nhóm** Chrome E2E `run_connected.py`).
- **Tài khoản / ghi chú tái lập:** Không chỉnh sửa mã nguồn production; có thể tái chạy trực tiếp toàn bộ bộ test cổng G3 qua `mvn -B clean test` với biến môi trường `RUN_NATIVE_POSTGRES_TESTS=true` và `POST_TEST_POSTGRES_URL` trỏ tới PostgreSQL.

