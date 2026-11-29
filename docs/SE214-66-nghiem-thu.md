# SE214-66 / GitHub #103 — Thông báo cho tác giả REVIEW khi Fanpage tiếp quản Place

## Phạm vi và căn cứ

- Issue: https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/103
- Jira: https://edison001002019.atlassian.net/browse/SE214-66 · liên quan SE214-41 (xác minh Fanpage), SE214-42, SE214-75
- SRS v1.4: BR-17, BR-19, mục 2.2. Phạm vi P1.
- Nhánh: `feature/103-fanpage-takeover-notification`, xây trên nhánh của SE214-75 (#89) vì dùng lại cơ chế thông báo chống trùng và lọc quyền của ticket đó.
- Phụ thuộc theo issue: #82 (SE214-42) và PO phê duyệt. Phần thông báo không dùng code của #82; cần PO xác nhận trước khi merge.

## Thay đổi

**fanpage-service**

- Khi Admin duyệt (APPROVE) đơn xác minh và Fanpage trở thành Official Fanpage của Place, gửi `FanpagePlaceVerifiedEvent(verificationId, fanpageId, placeId, reviewedBy, verifiedAt)` lên topic `fanpage-place-verified-events`, **chỉ sau khi transaction commit**. Thời điểm tiếp quản lấy sau lock và bước kiểm tra Place. Nếu gửi Kafka lỗi sau commit (lỗi ném ra ngay hoặc lỗi broker/metadata trả về qua `CompletableFuture`, ví dụ thiếu topic) thì ghi log `ERROR` kèm verificationId; lần duyệt vẫn trả APPROVED.
- Không gửi gì khi: nộp đơn (PENDING), từ chối, đơn bị đánh dấu xung đột (Place đã có Fanpage chính thức), duyệt lặp lại một đơn đã duyệt, hoặc transaction duyệt bị rollback.

**post-service**

- `GET /internal/places/{placeId}/review-authors?publishedUntil=<ISO-8601>` (không có route ở gateway): danh sách tác giả, mỗi người một lần, có REVIEW **đã xuất bản** tại đúng Place với `published_at <= publishedUntil`. Không tính SHARE, REVIEW ở Place khác, REVIEW đang chờ/bị loại/đã xóa, REVIEW đăng sau thời điểm tiếp quản. Endpoint chỉ đọc.

**notification-service**

- `FanpageTakeoverListener` nhận sự kiện, lấy danh sách tác giả từ post-service và tạo thông báo `FANPAGE_TAKEOVER` (target `PLACE`, không có actor) cho từng người: "Địa điểm bạn đã REVIEW vừa có Fanpage chính thức. REVIEW trước đó của bạn vẫn thuộc về bạn và không bị thay đổi."
- Id `fanpage-takeover:{verificationId}:{authorId}`: Kafka giao lại sự kiện không tạo thông báo trùng. Nếu post-service lỗi, listener ném lỗi; notification-service retry 10 lần với back-off 1s→60s (khoảng 5 phút) rồi mới bỏ qua và ghi log.
- Frontend không cần sửa: thông báo có target `PLACE` đã link tới `/places/{id}`.

REVIEW cũ không bị đụng tới: không service nào đổi `author_id` hay nội dung REVIEW khi Fanpage được duyệt.

## Đối chiếu AC

| AC | Kết quả local | Bằng chứng |
|---|---|---|
| Fanpage được xác minh và tiếp quản Place → thông báo cho tác giả đã viết REVIEW trước đó tại đúng Place | Đạt | `FanpageVerificationServiceTest.reviewDecision_approve_noConflict_marksApprovedAndUpdatesFanpage` (sự kiện đúng verification/page/place), `reviewDecision_approveInTransaction_announcesTakeoverOnlyAfterCommit`; `InternalPlaceReviewPostgresTest` (PostgreSQL thật: đúng Place, chỉ REVIEW đã xuất bản trước thời điểm tiếp quản, mỗi tác giả một lần); `FanpageTakeoverListenerTest.everyAuthorWhoReviewedThePlaceBeforeTheTakeoverIsNotifiedOnce`, `redeliveredTakeoverDoesNotDuplicateNotifications` |
| Đơn còn chờ hoặc bị từ chối không kích hoạt thông báo | Đạt | `submitVerification_validRequest_createsPendingRecord`, `reviewDecision_reject_marksRejectedWithReason`, `reviewDecision_approve_conflictExists_marksConflictAndThrows409_AT32`, `reviewDecision_repeatedApprove_returnsExistingApproved_idempotent`, `reviewDecision_concurrentApproval_sameRecord_keepsApproved_idempotent`, `reviewDecision_approveRolledBack_announcesNothing` — đều không gửi sự kiện |
| REVIEW cũ vẫn thuộc tác giả ban đầu | Đạt | `InternalPlaceReviewPostgresTest.listsEachAuthorOfAPublishedReviewAtThePlaceUpToTheTakeover` (author_id giữ nguyên); luồng duyệt Fanpage không ghi vào bảng `posts` |

## Kết quả chạy

Môi trường: JDK 17, PostgreSQL 16 thật, MongoDB 7 thật.

- Backend `mvn -o clean install -pl '!services/auth-service'`: BUILD SUCCESS, 908 test, 0 lỗi, 1 bỏ qua (`LegacyPostMediaMigrationMinioTest`, thiếu MinIO) — trước khi thêm 3 test ở lượt sửa review cuối.
- Test riêng của ticket: fanpage-service `FanpageVerificationServiceTest` 35/35 (lỗi gửi đồng bộ và bất đồng bộ đều được ghi log), notification-service `FanpageTakeoverListenerTest` 6/6 (có test với `NotificationAccessPolicy` thật khi post-service/user-service lỗi), post-service `InternalPlaceReviewPostgresTest` 3/3.

## Còn lại ngoài ticket

- Sự kiện được gửi sau commit nhưng chưa qua outbox: nếu fanpage-service dừng đúng giữa lúc commit và lúc gửi Kafka, thông báo của lần tiếp quản đó bị mất (đơn xác minh vẫn đúng). Cần outbox cho fanpage-service nếu muốn bảo đảm tuyệt đối; theo dõi tại `TD-NOTIF-01` trong `docs/TECH_DEBT.md`.
- Chưa smoke trên staging có Kafka/Eureka đầy đủ.
