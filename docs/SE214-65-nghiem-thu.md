# SE214-65 / GitHub #49 — Hồi quy Feed Follow và bộ đếm Reaction

## Phạm vi và căn cứ

- Issue: https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/49
- Jira: https://edison001002019.atlassian.net/browse/SE214-65
- Nhánh: `fix/49-feed-follow-reaction-count`, tách từ `main` tại `74a575a`. Reviewer chính: Tú.
- Truy vết: SRS v1.4 FR-02, FR-03, T-03, AT-08, F06, F07.

## Lỗi tìm thấy trong source trước khi sửa

| # | Hiện trạng | Hậu quả |
|---|---|---|
| F1 | `FeedFanoutService` chỉ đẩy bài cá nhân cho tác giả và Friend | Người theo dõi một chiều không bao giờ nhận bài PUBLIC của người mình theo dõi |
| F2 | Follow mới không nạp bài nào vào feed | Vừa Follow xong, feed vẫn trống cho tới khi người kia đăng bài mới |
| F3 | Follow không kiểm Block | Người đang bị Block vẫn tạo được quan hệ Follow và nhận event |
| R1 | Đổi loại Reaction (LIKE → LOVE) vẫn phát `ReactionEvent removed=false` | `post-service` cộng +1 lần nữa, tổng bị đếm trùng |
| R2 | Gửi lại cùng loại Reaction cũng phát event | Mỗi lần bấm lại cộng thêm 1 |
| R3 | Hai lần gỡ đồng thời đều phát `removed=true` | Tổng bị trừ 2 cho 1 Reaction |
| R4 | `applyReactionDelta` đọc entity, cộng rồi `save`; sửa/ghim/share Post cũng `save` cả entity | Lưu entity cũ ghi đè `reaction_count` mới (lost update) |
| R5 | Câu SQL cộng dồn chặn ở 0 (`greatest(..., 0)`) (phát hiện khi review PR #57) | Thêm và gỡ sát nhau, -1 đến trước +1: từ 0 thành 0 → 0 → 1 dù Reaction đã bị gỡ |
| F4 | Nạp bài khi Follow lấy 20 bài mới nhất rồi mới lọc quyền (phát hiện khi review PR #57) | 20 bài mới nhất là FRIENDS thì follower nhận danh sách rỗng dù ngay sau đó có bài PUBLIC |

## Thay đổi

**Feed Follow**
- `user-service`: endpoint nội bộ `GET /internal/users/{id}/follower-ids` trả danh sách người theo dõi, loại người ở một trong hai phía của Block. `follow()` từ chối khi đang có Block (409), không ghi row, không phát event.
- `feed-service`: bài PUBLIC được đẩy cho Friend và follower, bài FRIENDS chỉ cho Friend, bài PRIVATE chỉ cho tác giả. Danh sách gộp nên Friend cũng follow chỉ nhận một lần.
- `feed-service` nghe event `FOLLOW` và gọi `post-service` `GET /internal/posts/author/{authorId}/recent?viewerId=` để lấy tối đa 20 bài mới nhất mà follower **được phép đọc**. Giới hạn 20 áp dụng **sau** khi lọc quyền: SQL chỉ lấy các mức privacy người xem có thể đọc (người lạ/follower: PUBLIC, CUSTOM; Friend: thêm FRIENDS; tác giả: tất cả), rồi đọc tiếp từng trang cho tới khi đủ 20 bài qua `canView` hoặc hết bài. Mỗi lần nạp đọc tối đa 500 bài ứng viên để consumer không chạy quá lâu. Bài giữ thời điểm tạo làm điểm, bài đã có trong feed giữ nguyên vị trí.
- Khi đọc, feed vẫn hydrate qua batch có `viewerId`, nên post-service kiểm quyền lần cuối. Follow một chiều không cấp quyền Friend ở bất kỳ bước nào.

**Bộ đếm Reaction**
- `reaction-service`: chỉ phát event khi Reaction thực sự được tạo (+1) hoặc thực sự bị xóa (-1). Đổi loại hoặc gửi lại cùng loại không phát event. Insert đồng thời bị trùng khóa duy nhất được xử lý như đổi loại. Xóa dùng câu `delete` trả về số dòng, chỉ request xóa được dòng mới phát -1.
- `post-service`: `reaction_count` cập nhật bằng một câu SQL nguyên tử `reaction_count + delta`, **không chặn ở 0**. Phép cộng giao hoán nên thứ tự event không ảnh hưởng: mỗi Reaction được lưu sinh đúng một +1, mỗi lần xóa thực sự sinh đúng một -1, nên tổng cuối luôn bằng số Reaction đang lưu. Khi -1 đến trước +1, giá trị lưu tạm thời là -1; `Post.getReactionCount()` trả `max(giá trị, 0)` nên API và feed không bao giờ thấy số âm. Cột được đánh dấu `updatable = false`, nên `save` entity Post cũ không ghi đè được tổng.

## Kiểm thử hồi quy

| Kịch bản | Kỳ vọng | Test |
|---|---|---|
| Bài PUBLIC, có Friend và follower | Tác giả, Friend, follower mỗi người nhận 1 lần | `FeedFanoutServiceTest.fanout_personalPost_public_reachesFollowersWithoutBeingFriends` |
| Bài FRIENDS | Chỉ Friend, không hỏi follower | `fanout_personalPost_friends_neverReachesFollowOnlyUsers` |
| Bài PRIVATE | Chỉ tác giả | `fanout_personalPost_private_neverReachesFollowers` |
| user-service lỗi khi lấy follower | Friend vẫn nhận bài | `fanout_personalPost_public_followerFallbackNull_stillReachesFriends` |
| Follow mới | Chỉ bài post-service cho phép, đúng thời điểm tạo | `backfillFollow_addsOnlyPostsPostServiceAllowsAtTheirCreationTime`, `backfillFollow_nothingReadable_touchesNoFeed`, `backfillFollow_selfFollowOrMissingIds_isIgnored` |
| Follow-only vs Friend đọc bài cũ | Follower không truy vấn bài FRIENDS; Friend thấy cả FRIENDS | `PostServiceTest.recentVisibleByAuthor_followOnlyViewerNeverQueriesFriendsPosts`, `recentVisibleByAuthor_friendAlsoQueriesFriendsPosts`, `recentVisibleByAuthor_requestsNewestFirstWithinABoundedPage` |
| 20 bài ứng viên mới nhất đều không đọc được | Đọc tiếp trang sau, trả đủ 20 bài đọc được; dừng ở trang cuối | `recentVisibleByAuthor_readsNextPagesUntilLimitReadablePostsAreFound`, `recentVisibleByAuthor_stopsAtLastPageWithFewerPosts` |
| Truy vấn lọc privacy trên PostgreSQL | Chỉ trả bài thuộc các mức privacy được hỏi | `PlaceLinkedPostPostgresTest.recentByAuthorQueryFiltersPrivacyInSqlNewestFirst` |
| Block | Không Follow được; follower bị Block bị loại khỏi fanout | `FollowServiceTest.follow_whenBlockExistsEitherWay…`, `followerIds_excludesUsersOnEitherSideOfABlock` |
| Thêm → đổi → đổi → gửi lại → gỡ | Đúng 1 event +1 và 1 event -1, tổng ròng 0 | `ReactionServiceTest.addChangeRemove_sequence_publishesExactlyOnePlusAndOneMinus` |
| Đổi loại / gửi lại cùng loại | Không event | `upsert_existingReaction_updatesTypeInPlace…`, `upsert_sameTypeAgain_isIdempotentWithoutSaveOrEvent` |
| Hai lần thêm/gỡ đồng thời | Chỉ đếm 1 lần | `upsert_concurrentFirstReaction…`, `delete_concurrentRemovalAlreadyDeletedRow…` |
| Cộng/trừ trên PostgreSQL, lưu Post cũ xen giữa | Tổng = 2, nội dung sửa vẫn lưu | `PlaceLinkedPostPostgresTest.reactionCounterIsAtomicOrderIndependentAndNotOverwrittenByStalePostSave` |
| -1 đến trước +1 khi tổng là 0 | Lưu tạm -1 nhưng đọc ra 0; sau +1 tổng = 0, khớp số Reaction đang lưu | cùng test trên, và `PostServiceTest.reactionCount_transientNegativeSumIsReadAsZero` |

## Kiểm chứng ngày 23/11/2026 và 24/11/2026 (máy local, JDK 17, PostgreSQL 16 trong Docker)

| Lệnh | Kết quả |
|---|---|
| 24/11, sau khi sửa R5, F4: `mvn -o test -pl '!services/auth-service' -DargLine=-Duser.timezone=UTC` với biến môi trường PostgreSQL như CI | BUILD SUCCESS: 495 test, 0 fail, 0 skip (gồm 23 test `PlaceLinkedPostPostgresTest`) |
| `mvn -o test -pl '!services/auth-service'` với biến môi trường PostgreSQL như CI | BUILD SUCCESS: 490 test, 0 fail, 0 skip (gồm 22 test `PlaceLinkedPostPostgresTest`, 19 `ProposalPostgresTest`, 5 `PostMigrationPostgresTest`) |
| `mvn -o test -pl services/auth-service` | Module này không thay đổi. Lần chạy chung đầu tiên có 1 lỗi ở test đồng thời `RegisterPhonePostgresTest`; chạy riêng lại 2 lần đều đạt, nên đây là test chập chờn sẵn có |

Frontend không thay đổi: FE vẫn lấy tổng từ `/api/reactions/summary` sau mỗi thao tác và đọc `reactionCount` từ feed.

## Phần còn chờ

- Follow rồi hủy Follow: bài PUBLIC đã có trong feed vẫn còn, vì hệ thống không phát event khi hủy Follow (FollowService cố ý không thông báo). Khi đọc, bài vẫn qua kiểm quyền nên không lộ bài trái quyền. Nếu cần gỡ khỏi feed thì cần thêm event riêng, ngoài phạm vi ticket này.
- Chưa chạy end-to-end trên backend đầy đủ (Kafka, Redis, Eureka). Sau khi deploy staging, cần chạy lại các kịch bản ở trên bằng tài khoản thật: A đăng PUBLIC/FRIENDS, B follow A, C là Friend; đổi LIKE → LOVE → gỡ rồi tải lại feed để đối chiếu `reactionCount`.
