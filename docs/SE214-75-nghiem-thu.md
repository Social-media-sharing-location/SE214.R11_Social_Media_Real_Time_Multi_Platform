# SE214-75 / GitHub #89 — Thông báo cơ bản: danh sách và kiểm soát quyền riêng tư

## Phạm vi và căn cứ

- Issue: https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/89
- Jira: https://edison001002019.atlassian.net/browse/SE214-75 · liên quan SE214-25, SE214-37, SE214-62, SE214-64
- SRS v1.4: FR-03, FR-06, FR-09, FR-22, UC-SOC-07, `GET /api/notifications/me`.
- Nhánh: `feature/89-notification-privacy`. Reviewer chính: Tú.
- Ngoài phạm vi: thông báo cho tác giả REVIEW khi Fanpage tiếp quản Place (P1, SE214-66).

Rà soát Notification hiện có cho thấy bốn chỗ hở so với AC: (1) sửa/xóa thông báo của người khác trả 403, tức là xác nhận id đó tồn tại; (2) mỗi lần Kafka giao lại event (at-least-once) tạo thêm một bản ghi mới vì id ngẫu nhiên; (3) Follow và lời mời kết bạn gửi event bên trong transaction, nên transaction rollback vẫn sinh thông báo; (4) nội dung và liên kết thông báo được chốt lúc tạo, không theo quyền tại thời điểm xem (bị tag trong bài FRIENDS của người không phải bạn vẫn thấy tác giả và link bài; Block không có tác dụng). Ngoài ra kết quả duyệt đề xuất Place và việc bài chờ được đăng chưa có thông báo (chỉ có thông báo bài chờ bị loại).

## Thay đổi

**notification-service**

- `GET /api/notifications/me` chỉ truy vấn theo `recipientId` của người gọi (bắt buộc đăng nhập). Mỗi thông báo trả về dạng `NotificationResponse`, được lọc theo quyền **tại thời điểm xem** bởi `NotificationAccessPolicy`:
  - Block giữa người nhận và người tạo hành động (bất kỳ chiều nào) → thông báo bị ẩn khỏi danh sách, khỏi số chưa đọc và không được đẩy qua WebSocket.
  - Target là POST/COMMENT mà người nhận không còn đọc được (Post FRIENDS/CUSTOM của người không phải bạn, privacy bị thu hẹp sau đó, bài bị gỡ) → trả về dạng `restricted`: bỏ `actorId` (không lộ tác giả, kể cả tác giả REVIEW FRIENDS), bỏ `targetType/targetId` (không có link tới bài/media), nội dung trung tính.
  - Không kiểm tra được (post/comment/user-service lỗi) → `restricted` (fail closed).
  - Thông báo hệ thống về đề xuất/bài chờ của chính người nhận (POST_DISCARDED, PLACE_PROPOSAL, PENDING_POST) không cần kiểm tra.
  - Bản ghi gốc trong MongoDB không bị sửa; quyền được áp dụng lại mỗi lần xem.
- `PUT /{id}/read` và `DELETE /{id}` với thông báo của người khác trả **404** giống hệt id không tồn tại, không đổi dữ liệu.
- Id thông báo lấy từ chính event (`comment:{commentId}`, `reaction:{reactionId}`, `message:{messageId}`, `tag:{postId}:{user}`, `follow:…:{occurredAt}`, `friend-request:…:{status}:{occurredAt}`, `place-moderation:{eventId}`, `post-discarded:{eventId}`), lưu bằng `insert` để khóa chính MongoDB chặn bản trùng. Giao lại event không tạo bản ghi mới và giữ nguyên trạng thái đã đọc.
- Hai loại mới: `PLACE_PROPOSAL` (đề xuất được duyệt/bị từ chối, kèm lý do) và `PENDING_POST` (bài chờ đã được đăng).
- Kafka retry có back-off tăng dần (1s → 60s, 10 lần, khoảng 5 phút) để chờ service phụ thuộc khởi động lại; hết lượt thì ghi log và bỏ qua bản ghi.
- `unread-count`: một truy vấn đếm, trừ thông báo của actor bị Block (aggregation lấy actor riêng biệt, mỗi actor một lần kiểm tra).
- Gọi nội bộ qua Feign (timeout 2s): `post-service /internal/posts/{id}/comment-read-access`, `comment-service /internal/comments/{id}/reaction-read-access`, `user-service /internal/users/relationship`. Trong một trang, mỗi actor/target chỉ được hỏi một lần.

**post-service**

- Quyết định đề xuất Place ghi event `PROPOSAL_DECIDED` vào `post_outbox` **trong cùng transaction** với quyết định; replay cùng quyết định không ghi thêm. Mỗi bài chờ được đăng ghi `PENDING_POST_PUBLISHED` trong cùng transaction với việc đăng. Transaction lỗi thì không có event.
- `PostOutboxPublisher` phát hai loại này lên topic `place-moderation-events` (`PlaceModerationEvent`, `eventId` = id dòng outbox).

**user-service**

- Follow và lời mời kết bạn/chấp nhận chỉ gửi event **sau khi commit** (`AfterCommit`); rollback không gửi gì. Lỗi gửi Kafka sau commit được ghi log, không biến request đã lưu thành lỗi 500.

**frontend-web**

- Tải danh sách theo `last`/`totalPages`: một trang rỗng do lọc Block không còn làm dừng việc tải các trang cũ hơn.
- `notificationHref`: thông báo `restricted` hoặc thiếu target chỉ trỏ về `/notifications`; thêm link cho `PLACE` (`/places/{id}`) và `PROPOSAL` (`/proposals` khi bật `NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW=1`, mặc định `/notifications`). Không có actor thì hiển thị "Thông báo".

## Đối chiếu AC

| AC | Kết quả local | Bằng chứng |
|---|---|---|
| 1. Chỉ đọc được thông báo của chính mình, kể cả qua URL/API trực tiếp | Đạt | `NotificationServiceTest.listQueriesOnlyTheCallersNotifications`, `anotherUsersNotificationIsNotFoundForReadAndDeleteAndIsNeverChanged`, `markAllReadTouchesOnlyTheCallersUnreadNotifications`; `NotificationOwnershipMongoTest.eachUserListsOnlyTheirOwnAndCannotTouchSomeoneElses` (MongoDB thật) |
| 2. Phát đúng sự kiện thành công; không phát từ giao dịch thất bại; retry không trùng | Đạt | `ProposalDecisionPostgresTest` (PostgreSQL thật: 1 `PROPOSAL_DECIDED` dù replay 2 lần, 1 `PENDING_POST_PUBLISHED` mỗi bài, worker lỗi rollback không để lại event, broker lỗi thì outbox gửi lại); `G2GateAcceptancePostgresTest.scenario2…`; `RelationshipEventAfterCommitTest` (Follow/kết bạn rollback không gửi); `NotificationOwnershipMongoTest.redeliveredSocialEventsAreStoredOnce`, `PostDiscardedMongoTest` (MongoDB thật); `NotificationEventListenerTest.everySocialEventGetsAnIdDerivedFromTheEventItself` |
| 3. Nội dung/link theo quyền lúc truy cập; không lộ Post FRIENDS, tác giả REVIEW FRIENDS, media riêng tư; áp dụng Block | Đạt | `NotificationServiceTest.friendsPostTagIsRestrictedForAStrangerAndFullForAFriend`, `privacyNarrowedAfterCreationRestrictsTheExistingNotification`, `blockInEitherDirectionHidesTheNotificationFromListBadgeAndPush`, `failedChecksFailClosed`; frontend `notification-link.test.mjs`, `provider-sync.test.mjs` (restricted không có link/actor) |
| 4. Kiểm thử actor chủ thông báo, người lạ, Friend/Follow-only, Block, cập nhật privacy | Đạt | Ma trận dưới đây |

### Ma trận actor

| Actor | Tình huống | Kỳ vọng | Kết quả |
|---|---|---|---|
| Chủ thông báo | Xem, đánh dấu đã đọc, xóa thông báo của mình | Thấy đầy đủ, thao tác được | Pass |
| Chủ bài | Comment/Reaction trên bài của mình | Thấy actor và link bài | Pass |
| Người lạ | Gọi đọc/xóa id thông báo của người khác | 404 như id không tồn tại, dữ liệu không đổi | Pass |
| Friend | Bị tag trong bài FRIENDS | Thấy actor và link bài | Pass |
| Follow-only / người lạ | Bị tag trong bài FRIENDS | `restricted`: không actor, không link | Pass |
| Block (người nhận chặn actor) | Thông báo từ actor | Ẩn khỏi danh sách, số chưa đọc và WebSocket | Pass |
| Block (actor chặn người nhận) | Thông báo từ actor | Ẩn như trên | Pass |
| Cập nhật privacy | Bài PUBLIC đổi sang FRIENDS sau khi có thông báo | Thông báo cũ chuyển `restricted`, bản ghi gốc giữ nguyên | Pass |
| Dịch vụ phụ thuộc lỗi | post-service hoặc user-service không phản hồi | `restricted` (fail closed) | Pass |
| Người đề xuất | Đề xuất được duyệt / bị từ chối | 1 thông báo, kèm lý do khi từ chối | Pass |
| Tác giả bài chờ | Bài được đăng / bị loại | 1 thông báo mỗi bài | Pass |

## Kết quả chạy

Môi trường: JDK 17, PostgreSQL 16 thật (`POST_TEST_POSTGRES_URL`), MongoDB 7 thật (`NOTIFICATION_TEST_MONGO_URI`).

- Backend `mvn -o clean install -pl '!services/auth-service'` (auth-service không đổi): BUILD SUCCESS, 897 test, 0 lỗi, 1 bỏ qua (`LegacyPostMediaMigrationMinioTest`, thiếu MinIO). Cùng lệnh trên `main` (`ff31859`): 883 test, 0 lỗi, 1 bỏ qua.
- notification-service 47 test (gồm 6 test MongoDB thật), user-service 96 test, post-service 379 test (gồm các test PostgreSQL thật).
- Frontend `npm run typecheck`, `npm run lint`, `npm run test:unit`: 364/364.

## Còn lại ngoài ticket

- Chưa chạy smoke trên môi trường staging có Kafka/Eureka đầy đủ; cần chạy lại luồng tag/comment/duyệt đề xuất sau khi deploy.
- `totalElements` của danh sách là số trước khi lọc Block (cùng đánh đổi với các danh sách lọc quyền khác trong hệ thống); một trang có thể ít hơn `size`, kể cả rỗng. Frontend đã xử lý; client khác cần dựa vào `last`.
- Mỗi trang và mỗi lần đẩy WebSocket gọi đồng bộ tới post/comment/user-service (mỗi actor/target một lần, timeout 2s). Khi các service này chậm, danh sách và việc xử lý event chậm theo.
- Sự kiện Follow/kết bạn gửi sau commit nhưng chưa qua outbox: nếu service dừng giữa commit và lúc gửi thì mất thông báo đó.
- Thông báo đã lưu trước bản này dùng id ngẫu nhiên; chúng vẫn hiển thị và được lọc quyền như thường.
