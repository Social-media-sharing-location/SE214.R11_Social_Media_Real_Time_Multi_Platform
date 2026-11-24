# SE214-74 / GitHub #51 — Comment: tương tác và phân quyền xuyên API/Feed/Place

## Phạm vi và căn cứ

- Issue: https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/51
- Jira: https://edison001002019.atlassian.net/browse/SE214-74
- Nhánh: `fix/51-comment-access-control`, rebase lên `main` tại `e353745` (ban đầu tách từ `74a575a`). Reviewer chính: Tú.
- Truy vết: SRS v1.4 FR-03, FR-09, FR-21, UC-SOC-06, AT-37/49. Contract: `docs/sprint-0/PB-02_Ra_soat_API_Contract.md`.

Module Comment đã có sẵn (`comment-service` hỏi `post-service` qua endpoint nội bộ). Ticket này không tạo lại module, chỉ bổ sung các chỗ thiếu so với AC và thêm coverage.

## Lỗ hổng tìm thấy trong source trước khi sửa

| # | Hiện trạng | Vi phạm |
|---|---|---|
| G1 | Một endpoint `comment-access` dùng cho cả đọc và ghi; Place đóng vĩnh viễn trả `accessible=false` | Lịch sử Comment ở Place `PERMANENTLY_CLOSED` không đọc được (AC3) |
| G2 | Response Comment trả nguyên entity, có `targetOwnerId` | Lộ ID tác giả REVIEW qua payload/cache của người bình luận (AC2) |
| G3 | `POST /api/comments` bắt buộc client gửi `targetOwnerId`; FE gọi thêm `GET /api/posts/{id}` để lấy | Client cần biết danh tính tác giả để bình luận; bài typed trả `author.id`, không có `authorId`, nên request bị 400 (AC1, AC2) |
| G4 | Block chỉ được kiểm cho bài gắn Place | Người bị Block vẫn bình luận/react được trên Post legacy (AC3) |
| G5 | Đọc trái quyền trả 403 "You do not have permission" | Phân biệt được bài tồn tại hay không, khác với đọc Post trực tiếp trả 404 (AC2) |

## Thay đổi

- `post-service`: `commentAccess` (ghi) = xem được Post, Place còn nhận tương tác, và không có Block hai chiều với tác giả. Thêm `commentReadAccess` (đọc) = chỉ quyền xem Post, không trả `ownerId`. Endpoint mới `/internal/posts/{id}/comment-read-access`, không có route public ở Gateway.
- `comment-service`: `requireReadable` dùng endpoint đọc và trả 404 cho cả bài không tồn tại lẫn bài không được xem. `requireInteractive` (tạo/sửa) kiểm đọc trước, rồi kiểm ghi; bài đọc được nhưng bị Block/Place đóng trả 403. Owner lấy từ post-service, `targetOwnerId` từ client được bỏ qua. Response dùng `CommentResponse`, không có `targetOwnerId`/`deleted`.
- Xóa Comment của chính mình không phụ thuộc Block/Place: Block không tự xóa Comment cũ, tác giả vẫn tự quản lý được Comment.
- `reaction-service` dùng chung `comment-access`, nên Block trên Post legacy cũng chặn reaction mới.
- Frontend: `addComment` chỉ gửi `targetType/targetId/content/parentCommentId`, bỏ lượt `GET /api/posts/{id}`. Fixture mô phỏng đúng payload mới.

## Ma trận vai trò

| Vai trò / trạng thái | Đọc Comment | Tạo/sửa Comment | Bằng chứng |
|---|---|---|---|
| Tác giả bài | Có | Có (trừ Place đóng) | `PostCommentAccessTest.friendsShareOrReview…`, `author_neverNeedsARelationshipLookup` |
| Friend, SHARE/REVIEW FRIENDS | Có | Có | `friendsShareOrReview_onlyAuthorAndFriendMayReadOrComment` |
| Follow-only, bài FRIENDS | 404 | 404 | như trên |
| Follow-only / stranger, bài PUBLIC | Có | Có | `publicPlacePost_followerAndStrangerMayComment_blockedMayNot` |
| Stranger, bài FRIENDS | 404 | 404 | `friendsShareOrReview…`, `hiddenTarget_looksExactlyLikeAMissingOne` |
| Block (hai chiều), bài gắn Place | 404 | 404 | `publicPlacePost…` |
| Block (hai chiều) với tác giả Comment cha, không Block tác giả bài | Có | Reply 403; react Comment đó bị từ chối | `CommentBlockEnforcementTest.reply_toCommentOfBlockedAuthor…`, `reactionAccess_onCommentOfBlockedAuthor…` |
| Block, Post legacy PUBLIC | Có (giữ hành vi đọc cũ) | 403 | `legacyPost_blockStopsNewInteractionsButKeepsReadBehaviour` |
| Comment trước khi Block | Vẫn còn, tác giả vẫn xóa được; sửa bị 403 | — | `deleteComment_byAuthor…`, `updateComment_afterBlockOrPlaceClosure…` |
| Guest | Gateway trả 401 cho `/api/comments` | 401 | `JwtAuthenticationFilter` không có `/api/comments` trong danh sách public; `createComment_unauthenticated…` |
| Place PERMANENTLY_CLOSED | Có, theo quyền xem bài | 403 | `permanentlyClosedPlace_keepsHistoryReadable…`, `getTopLevelComments_readableClosedTarget…`, `PlaceLinkedPostPostgresTest.permanentlyClosedPlaceKeepsCommentHistoryReadableButRejectsNewComments` |
| Payload Comment | Không có `targetOwnerId` | — | `CommentControllerTest` (list/replies/create), `readAccessNeverReturnsTheOwnerId` |

## Kiểm chứng ngày 23/11/2026 (máy local, JDK 17, Node 26)

| Lệnh | Kết quả |
|---|---|
| `mvn -o -pl services/comment-service,services/post-service,services/reaction-service,services/notification-service -am test` | BUILD SUCCESS. common-lib 14, post-service 133 (39 skip PostgreSQL), comment-service 40, reaction-service 22, notification-service 30; 0 fail |
| `npm run lint`, `npm run typecheck` | Đạt |
| `npm run test:unit` | 153/153 pass |
| `npm run build` + `python tests/run_connected.py` (fixture HTTP/STOMP, Chrome headless) | Tất cả kịch bản pass, gồm comment failure/retry và kiểm request không gửi `targetOwnerId` |

## Kiểm chứng sau rebase ngày 24/11/2026 (máy local, JDK 17, PostgreSQL 16 tạm)

Sau rebase, `main` đã có `CommentBlockGuard` (#61): reply vào Comment của người có Block hai chiều với mình bị 403, không lưu và không phát event; user-service lỗi thì trả 503 thay vì cho qua. Test của guard được chỉnh để stub `requireInteractive`, vì `createComment` ở nhánh này kiểm quyền ghi thay cho quyền đọc.

| Lệnh | Kết quả |
|---|---|
| `mvn -o -pl services/comment-service,services/post-service,services/reaction-service,services/notification-service -am test` với `POST_TEST_POSTGRES_URL` | BUILD SUCCESS. common-lib 14, post-service 222 (0 skip, gồm `PlaceLinkedPostPostgresTest`), comment-service 46, reaction-service 26, notification-service 35 (3 skip sẵn có); 0 fail |
| `npm run typecheck`, `npm run lint`, `npm run test:unit` | Đạt, 177/177 |

## Phần còn chờ

- AC4 yêu cầu ghi kết quả trên backend thật. Workflow `backend-release.yml` chỉ deploy môi trường `staging` từ `main` (cần `STAGING_DEPLOY_ENABLED` và reviewer duyệt), nên nhánh PR chưa thể lên staging; hiện mới có bằng chứng unit/PostgreSQL/fixture. Sau khi merge và deploy staging, cần chạy lại ma trận vai trò ở trên bằng 5 tài khoản (tác giả, Friend, Follow-only, stranger, bị Block) và một Place chuyển sang `PERMANENTLY_CLOSED`, rồi bổ sung status/body vào mục này.
