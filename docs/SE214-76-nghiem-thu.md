# SE214-76 / GitHub #104 — Lưu bài viết: xác minh API Saved và bổ sung giao diện

## 1. Tóm tắt và liên kết issue

- **GitHub Issue:** https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/104
- **Jira:** https://edison001002019.atlassian.net/browse/SE214-76
- **Baseline đã merge:** PR `#122` (`526a196`, merge ngày `2026-11-27`) trên `main` (`bfc905e`) đã hoàn thiện bộ lọc quyền trong `ReactionTargetAccessService.isVisibleForSaved` / `SavedItemService`, toàn bộ giao diện Saved (`saved-contract.ts`, `SocialProvider`, `PostCard`, `PlaceDetail`, `ProfileScreen`, `i18n.ts`), fixture Chrome E2E `test_connected_saved.py`, và ghi nhận nợ kỹ thuật `TD-REACTION-01`.
- **Nhánh bổ sung / hoàn thiện (`Relates to #104`):** `feature/104-se214-76-completion` — đóng 4 khoảng trống còn lại sau PR `#122`:
  1. Chặn tham số phân trang không hợp lệ (`page < 0 || size < 1 || size > 100`) tại `SavedItemController.listMine` bằng HTTP `400 Bad Request` (`BadRequestException("Invalid page parameters: page must be >= 0 and size must be between 1 and 100")`) thay vì `IllegalArgumentException` → HTTP `500`.
  2. Bổ sung `SavedItemControllerTest` (`MockMvc` + `GlobalExceptionHandler`, bao gồm giá trị biên `size=1`, `size=100`) và `SavedItemPrivacyAcceptancePostgresTest` (`@DataJpaTest` trên PostgreSQL thật với `RUN_NATIVE_POSTGRES_TESTS=true`, schema `saved_se214_76_test`).
  3. Bổ sung kiểm thử hồi quy `PostServiceTest.updatePost_publicToFriendsDowngrade_revokesBatchAndSavedAccessForNonFriends` cho bài viết legacy hạ quyền `PUBLIC → FRIENDS` trên cả `/api/posts/batch` (`getVisiblePostsByIds`) và `/internal/posts/{id}/comment-access` (`commentAccess`).
  4. Lập hồ sơ nghiệm thu AC1–AC4 tại tài liệu này (`docs/SE214-76-nghiem-thu.md`).

---

## 2. Đối chiếu Acceptance Criteria (AC1–AC4)

| AC | Tiêu chí nghiệm thu | Thành phần thực thi | Bằng chứng kiểm thử | Trạng thái local / phạm vi xác minh |
|---|---|---|---|---|
| **AC1** | Lưu/bỏ lưu từ Feed (`PostCard`), `PlaceDetail` (card `FULL`) và tab `Đã lưu` (`?tab=saved`); không trùng bản ghi; bỏ lưu trong transaction; giữ thứ tự mới lưu trước sau reload; chặn `page`/`size` sai (`400`) và guest (`401`) | `SavedItemController`, `SavedItemService`, `SavedItem` (`uk_saved_item_target_user`), `SocialProvider`, `PostCard`, `PlaceDetail`, `ProfileScreen` | `SavedItemControllerTest` (3/3); `SavedItemServiceTest` (16/16); `SavedItemPrivacyAcceptancePostgresTest.ac1_saveIdempotencyRecencyOrderTransactionalDeleteAndValidation`; `saved-contract.test.mjs` (4/4); `saved-ui.test.mjs`; `provider-sync.test.mjs`; `test_connected_saved.py` | **Unit/MockMvc & FE unit PASS** (Postgres test cần `RUN_NATIVE_POSTGRES_TESTS=true` trên CI; Chrome E2E cần build ngoài cross-drive junction) |
| **AC2** | Thu hồi hiển thị động khi bài chuyển `PUBLIC → FRIENDS`, unfriend hoặc Block hai chiều (cả bài gắn Place lẫn bài legacy); đóng Place (`PERMANENTLY_CLOSED`) chặn lưu mới (`409 PLACE_CLOSED`) nhưng giữ lịch sử đã lưu và cho phép bỏ lưu; ẩn các dòng legacy `REEL`/`STORY` | `ReactionTargetAccessService.isVisibleForSaved`, `SavedItemService.listMine`/`getMine`, `PostService.getVisiblePostsByIds`/`commentAccess`, `PostAudienceService.updateVisibility` (`409 VISIBILITY_DOWNGRADE_NOT_ALLOWED`) | `ReactionTargetAccessServiceTest` (13/13); `SavedItemServiceTest`; `PostServiceTest.updatePost_publicToFriendsDowngrade_revokesBatchAndSavedAccessForNonFriends`; `FriendsReviewAnonymityTest.publicToFriendsIsRejected`; `SavedItemPrivacyAcceptancePostgresTest.ac2_revocationAfterDowngradeUnfriendBlockClosedPlaceAndLegacyRetiredRows`; `provider-sync.test.mjs`; `test_connected_saved.py` | **Unit/MockMvc & FE unit PASS** (Postgres acceptance test chờ CI `RUN_NATIVE_POSTGRES_TESTS=true`) |
| **AC3** | `FRIENDS REVIEW` ẩn danh không rò rỉ cho guest (`401`), stranger, follow-only và tài khoản bị Block (`404` không lộ `targetOwnerId`/sự tồn tại, không ghi DB, ẩn nút Lưu trên `PlaceDetail`) | `ReactionTargetAccessService`, `SavedItemController` + `HeaderAuthFilter`, `PlaceDetail` | `ReactionTargetAccessServiceTest.isVisibleForSaved_unfriendedOrHiddenOrFriendsReviewOutsider_returnsFalse`; `SavedItemPrivacyAcceptancePostgresTest.ac3_friendsReviewOutsiderZeroLeakMatrix`; `saved-ui.test.mjs`; `test_connected_saved.py` | **Unit & FE unit PASS** (Postgres acceptance test chờ CI `RUN_NATIVE_POSTGRES_TESTS=true`) |
| **AC4** | Tài liệu kiểm chứng AC1–AC4, ma trận actor, kết quả chạy thực tế và ranh giới kỹ thuật rõ ràng | `docs/SE214-76-nghiem-thu.md` (cập nhật bổ sung sau `docs/reports/2026-10-25-ui-backend-integration.md` trước PR `#122`) | Báo cáo này + output thực thi bên dưới (**giới hạn:** chưa chạy nối trực tiếp hai service `reaction-service` → `post-service` trên runtime thật; xem mục 5) | **Đạt phạm vi tách biệt từng service** (chờ chạy nối thật trên môi trường staging đa dịch vụ) |

---

## 3. Ma trận Actor và Kịch bản

| Actor / Tình huống | Endpoint / Giao diện | Kỳ vọng hợp đồng | Kiểm thử bảo vệ |
|---|---|---|---|
| **Guest** (thiếu `X-User-Id`) | `PUT /api/saved`, `DELETE /api/saved`, `GET /api/saved/me`, `GET /api/saved/mine` | HTTP `401`, `saved_items` giữ nguyên `0` ghi mới | `SavedItemPrivacyAcceptancePostgresTest.ac1_*`, `ac3_*` |
| **User — tham số phân trang sai** (`page=-1`, `size=0`, `size=101`) | `GET /api/saved/mine` | HTTP `400`, `message = "Invalid page parameters: page must be >= 0 and size must be between 1 and 100"`, không gọi `SavedItemService` | `SavedItemControllerTest.listMine_invalidPageOrSize_returns400BadRequestWithoutCallingService`, `SavedItemPrivacyAcceptancePostgresTest.ac1_*` |
| **User — tham số target rỗng/blank** | `PUT /api/saved`, `DELETE /api/saved`, `GET /api/saved/me` | HTTP `400` | `SavedItemServiceTest.saveUnsaveAndGetMine_rejectNullOrBlankTargetId`, `SavedItemPrivacyAcceptancePostgresTest.ac1_*` |
| **User — lưu trùng cùng `POST`** | `PUT /api/saved` lặp lại | HTTP `200`, tái sử dụng đúng `1` dòng qua `uk_saved_item_target_user` | `SavedItemServiceTest`, `SavedItemPrivacyAcceptancePostgresTest.ac1_*` |
| **User — bỏ lưu & tải lại** | `DELETE /api/saved` → `GET /api/saved/me`, `GET /api/saved/mine` | `@Transactional` xóa dòng; `GET /api/saved/me` trả `data` null/vắng mặt; `GET /api/saved/mine` loại khỏi danh sách | `SavedItemServiceTest.unsave_opensTransactionBeforeDeletingCurrentUsersSavedItem`, `SavedItemPrivacyAcceptancePostgresTest.ac1_*` |
| **Friend / Author trên `FRIENDS REVIEW`** | `PUT /api/saved`, `GET /api/saved/me` | HTTP `200`, lưu và đọc được | `SavedItemPrivacyAcceptancePostgresTest.ac3_*` |
| **Stranger / Follow-only / Blocked trên `FRIENDS REVIEW`** | `PUT /api/saved`, `GET /api/saved/me`, `PlaceDetail` | HTTP `404` không lộ `targetOwnerId`/tồn tại, không ghi DB; UI ẩn nút Lưu | `SavedItemPrivacyAcceptancePostgresTest.ac3_*`, `saved-ui.test.mjs`, `test_connected_saved.py` |
| **Hạ quyền legacy `PUBLIC → FRIENDS`** | `PostService.updatePost` → `/api/posts/batch` & `/internal/posts/{id}/comment-access` & `/api/saved/*` | Guest/stranger mất quyền ở cả batch và comment-access (`exists=false`), `/api/saved/mine` ẩn bài, `/api/saved/me` trả `404`; Friend & Author vẫn đọc được | `PostServiceTest.updatePost_publicToFriendsDowngrade_revokesBatchAndSavedAccessForNonFriends`, `SavedItemPrivacyAcceptancePostgresTest.ac2_*` |
| **Hạ quyền bài gắn Place (`PUBLIC → FRIENDS`)** | `PATCH /api/posts/{id}/visibility` | Từ chối HTTP `409 VISIBILITY_DOWNGRADE_NOT_ALLOWED` (BR-09) | `FriendsReviewAnonymityTest.publicToFriendsIsRejected`, `PostAudienceControllerTest` |
| **Block hai chiều (bài legacy hoặc bài gắn Place)** | `GET /api/saved/mine`, `GET /api/saved/me`, `DELETE /api/saved` | Ẩn khỏi `mine`, trả `404` ở `me`, không đếm vào `totalElements`; vẫn cho phép `DELETE /api/saved` để dọn danh sách | `ReactionTargetAccessServiceTest.isVisibleForSaved_blockedLegacyPost_returnsFalse`, `SavedItemPrivacyAcceptancePostgresTest.ac2_*` |
| **Place `PERMANENTLY_CLOSED`** | `PUT /api/saved` (bài chưa lưu) vs `GET /api/saved/mine`, `GET /api/saved/me`, `DELETE /api/saved` (bài đã lưu) | Lưu mới trả `409 PLACE_CLOSED`; bài đã lưu trước vẫn hiện trong lịch sử và bỏ lưu được (`200`) | `SavedItemControllerTest.save_onClosedPlace_returns409PlaceClosed`, `SavedItemPrivacyAcceptancePostgresTest.ac2_*`, `saved-ui.test.mjs` |
| **Dữ liệu legacy `REEL` / `STORY` trong `saved_items`** | `GET /api/saved/mine`, `GET /api/saved/me` | Không gọi RPC sang post/comment-service; bị lọc khỏi `mine`, không tăng `totalElements`, trả `404` ở `me` | `ReactionTargetAccessServiceTest.isVisibleForSaved_legacyReelAndStory_returnsFalseWithoutRpc`, `SavedItemPrivacyAcceptancePostgresTest.ac2_*` |

---

## 4. Kết quả kiểm thử đã quan sát trực tiếp

### 4.1 Môi trường thực thi local

- **OS / Runtime:** Windows, Host JDK `26` (`JAVA_HOME=C:\Program Files\Java\jdk-26`, Maven Wrapper `3.9.16` kèm `-Dlombok.version=1.18.42 -DargLine="-Dnet.bytebuddy.experimental=true"`), Node.js, Python 3.
- **Cơ sở dữ liệu:** Dịch vụ `postgresql-x64-18` đang chạy nhưng chưa cấu hình biến môi trường `RUN_NATIVE_POSTGRES_TESTS=true` / `POST_TEST_POSTGRES_*` trong phiên làm việc local, do đó các bài test gắn `@EnabledIfEnvironmentVariable(named = "RUN_NATIVE_POSTGRES_TESTS", matches = "true")` bị **SKIPPED** có chủ đích ở lượt chạy local và sẽ thực thi đầy đủ trên job CI `Build and test` (Temurin JDK 17 + PostgreSQL native).

### 4.2 Lệnh và số liệu quan sát được

| Hạng mục | Lệnh đã chạy | Kết quả quan sát |
|---|---|---|
| **Backend (`common-lib`, `post-service`, `reaction-service`)** | `mvn -B -pl services/reaction-service,services/post-service -am test -Dlombok.version=1.18.42 -DargLine="-Dnet.bytebuddy.experimental=true"` | **Exit `0` (`BUILD SUCCESS`)**<br>- `common-lib`: `17` run, `0` fail, `0` error, `0` skipped<br>- `post-service`: `387` run, `0` fail, `0` error, `117` skipped (native PostgreSQL tests; `270` unit test chạy và đạt, gồm `PostServiceTest` `70/70`)<br>- `reaction-service`: `58` run, `0` fail, `0` error, `4` skipped (`G3ReactionPrivacyAcceptancePostgresTest` `1` + `SavedItemPrivacyAcceptancePostgresTest` `3`; `54` unit/MockMvc test chạy và đạt: `SavedItemControllerTest` `3/3`, `ReactionControllerTest` `2/2`, `SavedItemServiceTest` `16/16`, `ReactionTargetAccessServiceTest` `13/13`, `ReactionServiceTest` `20/20`) |
| **Frontend lint, typecheck & unit** | `cd frontend-web && npm run lint && npm run typecheck && npm run test:unit` | **Exit `0`**: `eslint src` clean (`0` errors); `tsc --noEmit` clean; `node --experimental-strip-types --test tests/*.test.mjs` đạt **`542/542` PASS** (`0` fail, `0` skipped) |
| **Saved contract unit test** | `node --experimental-strip-types --test frontend-web/tests/saved-contract.test.mjs` | **Exit `0`**: **`4/4` PASS** |
| **PR & merge validation scripts** | `python .github/scripts/test_validate_pr.py -v && python .github/scripts/test_merge_pr.py -v` | **Exit `0`**: `test_validate_pr.py` **`5/5` PASS**; `test_merge_pr.py` **`6/6` PASS** |
| **Next.js Webpack build + Chrome E2E local** | `cd frontend-web && npm run build` | **Không chạy được trên worktree cross-drive local** do junction `node_modules` từ ổ `C:` trỏ sang ổ `D:` gây lỗi phân giải đường dẫn tương đối Webpack (`./d:/...`); thành phần `frontend-web/` không thay đổi so với `main`, bộ Chrome E2E `test_connected_saved.py` cần xác nhận qua job CI `Test and build native Next.js UI` |

---

## 5. Ranh giới phạm vi và nợ kỹ thuật đã thống nhất giữ nguyên

- **`TD-REACTION-01` (`docs/TECH_DEBT.md:146-152`):** Được chấp nhận hoãn tại PR `#122` (`9397353`). `SavedItemService.listMine` kiểm quyền từng mục qua `postAccessClient.check` với trần quét thô `maxRawScan <= 1000`, dẫn đến `totalElements` là cận dưới (`offset + pageSize + 1` trong phạm vi `maxRawScan`). Đánh đổi này không chặn AC1–AC4 của `#104` và sẽ xử lý khi bổ sung batch access RPC ở `post-service`.
- **`TD-POST-05` (`docs/TECH_DEBT.md:19, 102`):** `/api/posts/batch` trả thực thể `Post` legacy chưa kèm các trường typed; frontend `SocialProvider` giữ nguyên metadata typed đã cache (`provider-sync.test.mjs`).
- **Ranh giới mock giữa `reaction-service` và `post-service` (so với AC4):** `SavedItemPrivacyAcceptancePostgresTest` chạy trên PostgreSQL thật ở phía `reaction-service` nhưng đang mock `PostAccessClient` (`@MockBean`) — tức chứng minh `reaction-service` ẩn bài đúng khi `post-service` trả từ chối quyền. Chiều quyết định quyền thực tế của `post-service` được kiểm chứng độc lập trong `PostServiceTest` và `FriendsReviewAnonymityTest`; hai service chưa được chạy nối trực tiếp với nhau qua HTTP/Feign trên một cụm backend thật trong PR này.
