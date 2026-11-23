# SE214-25 — Quyết định Proposal và xử lý bài chờ

## Phạm vi và căn cứ

- Jira: https://edison001002019.atlassian.net/browse/SE214-25 ; phụ trách Minh Hoàng, reviewer chính Tú.
- Nhánh local: `feature/SE214-25-proposal-decisions`, đã rebase lên đỉnh `origin/main` (sau khi các PR #22, #26, #27, #28, #31, #32 đã merge).
- SRS v1.4: FR-06, BR-34, D-03, AT-02–04/22. API: `PB-02_OpenAPI.json`, POST `/api/place-proposals/{id}/decision`. D-06 yêu cầu transaction quyết định riêng và transaction riêng cho từng Post.
- Đã tích hợp trực tiếp và kiểm chứng liên thông trọn vẹn với API tạo Proposal của SE214-22 và API tạo bài viết của SE214-26.
- Jira ở trạng thái In Progress. Sẵn sàng tạo Pull Request cho Tech Lead review theo quy trình local.

## Hành vi triển khai

1. Gateway xác thực JWT, gỡ header danh tính do client cung cấp. Backend yêu cầu ADMIN và xác minh tài khoản hiện tại còn ACTIVE/còn ADMIN từ auth-service **trước transaction**.
2. Kiểm JSON theo contract, reason bắt buộc khi REJECT. APPROVE dùng vị trí Proposal đã đủ hoặc vị trí Admin gửi; phải có địa chỉ và cặp tọa độ hữu hạn trong miền hợp lệ. Không thêm tham số liên kết Place ngoài contract.
3. Trong một transaction: khóa idempotency theo actor/key/thao tác, khóa Proposal, tạo đúng một Place và sao chép secondary categories khi duyệt, lưu decided_by/decided_at, ghi job xử lý bài chờ và response idempotency. Hash gồm Proposal ID và JSON sắp thứ tự trường; retry sau restart không phụ thuộc thứ tự Map.
4. Retry cùng key/payload trả response lưu. Key cũ với payload/resource khác trả 409 IDEMPOTENCY_KEY_REUSED. Key mới cùng quyết định trả quyết định đã có, không tạo Place/job khác; quyết định ngược trả 409 PROPOSAL_ALREADY_DECIDED. Không ghi đè lý do/vị trí của quyết định đã chốt.
5. Worker đọc job đã commit; mỗi transaction xử lý tối đa một Post, khóa job để giữ thứ tự created_at rồi ID. Không dùng SKIP LOCKED trên Post để vượt bài cũ hơn. Giữ thứ tự Place row → author/Place advisory lock giống #10.
6. Duyệt: chuyển bài hợp lệ từ PENDING_PLACE sang PUBLISHED, chuyển reference sang Place, giữ privacy, publishedAt do server quyết định, ghi ledger cho REVIEW và POST_CREATED outbox cùng transaction. Ledger của bài đã xóa vẫn có hiệu lực. Đúng 30×24 giờ được đăng.
7. Từ chối: DISCARDED, lưu lý do và POST_DISCARDED outbox cho tác giả. REVIEW vi phạm cooldown cũng DISCARDED, kèm retryAt trong thông báo; không tự đăng về sau. Nếu Place bị đổi sang trạng thái không nhận bài hoặc category không còn khớp attribute trong khi job đang chờ, bài cũng bị loại có lý do.
8. Outbox retry khi Kafka lỗi. Notification consumer insert theo `_id = post-discarded:<eventId>` để MongoDB dedupe đồng thời, giữ trạng thái đã đọc. Sau lỗi websocket có thể đẩy lại **cùng ID**; client có thể nhận lặp realtime, DB chỉ có một document. REST notification vẫn là nguồn để tải lại khi mất realtime.

Không gọi media-service hoặc thay implementation tạo Proposal của #22. SRS/contract không có lựa chọn placeId trong ProposalDecision, nên endpoint này tạo Place mới cho Proposal duyệt; không tự thêm API chọn Place có sẵn.

## Thiết kế kiểm thử và truy vết

| Unit | Nguồn | Logic | Kỹ thuật | Mục tiêu |
|---|---|---|---|---|
| U1 | AC2, AT-03 | Vòng đời Proposal và retry | State Transition | Tất cả 4 chuyển hợp lệ + 2 chuyển ngược bị cấm |
| U2 | AC1/3/4, AT-02/04/22 | Bài chờ, quyết định và cooldown | State Transition + BVA guard | Các nhánh publish/discard; ngay trước/đúng/sau mốc 30 ngày |
| U3 | AC2, D-06 | Cạnh tranh và phục hồi | Các flow API/DB chạy đồng thời | Place/Post/ledger/notice không trùng, không bỏ sót pending |
| U4 | Contract ADMIN, location | Quyền/validation trực tiếp | Phân vùng input/quyền | Guest/User/Admin khóa/thu hồi quyền; payload và vị trí thiếu/sai |

U1/U2 tách riêng vì quyết định và publication có hai điểm commit độc lập. U3 kiểm lỗi sau commit, không chỉ HTTP thành công. Các ID TC dưới đây là nhãn local để liên kết vào tên test trong suite.

### Mô hình trạng thái

Proposal bắt đầu PENDING; APPROVED và REJECTED là trạng thái cuối (retry là self-loop, không phải quyết định mới).

| State / event | APPROVE hợp lệ | REJECT hợp lệ |
|---|---|---|
| PENDING | T1 → APPROVED / Place + job | T2 → REJECTED / job, không Place |
| APPROVED | T3 → APPROVED / trả quyết định cũ | T5 → 409 / giữ APPROVED |
| REJECTED | T6 → 409 / giữ REJECTED | T4 → REJECTED / trả quyết định cũ |

| Post state / event | Worker approve, đủ điều kiện | Worker approve, cooldown | Worker reject |
|---|---|---|---|
| PENDING_PLACE | T7 → PUBLISHED + outbox (+ledger REVIEW) | T8 → DISCARDED + notice/retryAt | T9 → DISCARDED + notice |
| PUBLISHED | Guard bỏ qua, không publish lần hai | Guard bỏ qua | Guard bỏ qua |
| DISCARDED | Guard bỏ qua, không tự đăng lại | Guard bỏ qua | Guard bỏ qua |

Job kết thúc khi không còn PENDING_PLACE; lỗi transaction giữ nguyên bài và job để chạy lại. PENDING không có quyết định thì chưa có job và không được worker xuất bản.

| Path | Chuyển được kiểm | Test |
|---|---|---|
| PATH-1 approve → retry → publish → retry worker | T1/T3/T7 | TC-U1-01, TC-U2-01 |
| PATH-2 reject → retry → discard → opposite approve | T2/T4/T9/T6 | TC-U1-02, TC-U2-02 |
| PATH-3 approve → opposite reject | T1/T5 | TC-U1-03 |
| PATH-4 approve → cooldown discard → retry worker | T1/T8 | TC-U2-03 |

### Biên cooldown

Nguồn D-03: delta = thời gian xuất bản server hiện tại − publishedAt REVIEW trước cùng tác giả/Place. Phân vùng delta < 30 ngày bị loại; delta ≥ 30 ngày hợp lệ. Bước kiểm thử 1 giây (lựa chọn độ phân giải test, lưu DB vẫn giữ precision timestamp).

| Delta | Kỳ vọng | Test |
|---|---|---|
| 30×86400 − 1 giây | DISCARDED, retryAt = now + 1 giây; không ledger mới | TC-U2-03 / tham số -1 |
| 30×86400 giây | PUBLISHED + ledger | TC-U2-03 / tham số 0 |
| 30×86400 + 1 giây | PUBLISHED + ledger | TC-U2-03 / tham số 1 |

### Case và bằng chứng quan sát được

| ID | Tên test / flow | Kỳ vọng | Nguồn |
|---|---|---|---|
| TC-U1-01 / TC-U2-01 | pendingRemainsHiddenUntilSeparateProcessingCommitThenPublishesOnceWithPrivacy | Một Place/job, giữ FRIENDS, publication timestamp và ledger đúng; hai POST_CREATED cho hai Post | AC1/2, AT-02/03 |
| TC-U1-02 / TC-U2-02 | rejectDiscardsBothTypesAndWritesOneNotificationPerPostWithoutPublishing | Hai DISCARDED/two notice, không Place/ledger, retry không thêm event; reverse approve 409 | AC3, AT-04 |
| TC-U1-03 | oppositeDecisionAndChangedPayloadReuseCannotMutateApprovedProposal | Opposite 409, changed key payload 409, một Place | AC2, AT-03 |
| TC-U2-03 | cooldownUsesPublicationTimeAtThirtyDayBoundary | 3 giá trị biên như bảng trên, ledger cũ vẫn có hiệu lực khi Post trước đã xóa | AC4, D-03/AT-22 |
| TC-U2-04 | equalCreationTimesUseIdOrderAndOnlyFirstReviewPublishes | a publish, b discard, một ledger | D-06, AC4 |
| TC-U3-01 | concurrentApprovalCreatesExactlyOnePlace | Hai request Admin với key khác cùng duyệt, một Place/job | AC2 |
| TC-U3-02 | concurrentOppositeDecisionsLeaveOnlyOneFinalOutcome | Một quyết định/job; bên còn lại 409 | AC2/3 |
| TC-U3-03 | concurrentCreationAndDecisionCannotStrandAPendingPost | Tạo bài commit trước thì worker thấy; commit sau thì 409; không pending bị bỏ lại | AC1/2 |
| TC-U3-04 | concurrentDirectReviewAndPendingPublicationShareCooldownLock | Chỉ một REVIEW published và một ledger | AC4 |
| TC-U3-05 | concurrentWorkersDoNotPublishSamePostOrSkipOlderReview | Một publish/ledger, một discard; đúng thứ tự ID | D-06 |
| TC-U3-06 | decisionRollbackDoesNotLeavePlaceOrJobOrIdempotencyRecord | Cố ý lỗi insert job, mọi thay đổi decision rollback | AC2 |
| TC-U3-07 | workerFailureRollsBackOnePostAndCanResumeAfterRestart | Cố ý lỗi outbox, Post/ledger rollback, Place quyết định vẫn tồn tại; resume publish đủ | AC2/3 |
| TC-U3-08 | discardedOutboxRetriesBrokerFailureAndDispatchesTypedNotificationEvent | Send thất bại giữ outbox; retry ack mới đánh dấu, đúng topic/recipient | AC3/4 |
| TC-U3-09 | PostDiscardedMongoTest (3 case) | Mongo thật: duplicate/concurrent delivery chỉ một notice, giữ read flag; websocket fail rồi retry không ghi trùng | AC3/4 |
| TC-U4-01 | adminHttpAuthorizationAndAccountRevocationAreEnforced | Guest/User/ADMIN bị khóa hoặc thu hồi ADMIN đều bị từ chối, không Place | Contract/quyền |
| TC-U4-02 | confirmationRequiresCompleteLocationButAdminCanCorrectIt | Vị trí thiếu bị từ chối; Admin bổ sung tọa độ biên hợp lệ và address | Contract location |
| TC-U4-03 | invalidPayloadsDoNotChangeProposal (9 case) | Object/decision/reason/field/tọa độ sai không tạo Place/job | Contract |
| TC-U4-04 | missingKeyAndMissingProposalFailWithoutSideEffects | 400 key thiếu, 404 Proposal không tồn tại | Contract |

Các case idempotencyIncludesResourceAndIsScopedToActor và canonicalReplayAcceptsDifferentJsonFieldOrder bổ sung chống replay sai tài nguyên/actor và thứ tự JSON. Test tạo bài sau quyết định kiểm riêng không có pending bị bỏ lại.

Coverage mục tiêu U1: 4/4 chuyển hợp lệ và 2/2 chuyển ngược; U2: cả ba nhánh nghiệp vụ T7/T8/T9, 3/3 điểm BVA đã chọn. Không tuyên bố bao phủ mọi lịch xen kẽ thread, mọi lỗi vận hành, hoặc toàn bộ miền tọa độ chỉ từ các case này.

## Kiểm chứng

Ngày 21/11/2026: `mvn package` **BUILD SUCCESS toàn reactor** với Java 17, PostgreSQL 18.3 native và MongoDB 8.0.16 native trên macOS arm64. Tổng 626 test được phát hiện: **616 pass, 10 skip theo điều kiện môi trường, 0 failure/error**. Post-service có 127 test không skip (30 ProposalDecisionPostgresTest, 21 PlaceLinkedPostPostgresTest, 5 migration và các test API/legacy); PostDiscardedMongoTest có 3 test thật, không skip. Các auth/group PostgreSQL suites chưa bật trong lệnh này, không coi là đã chạy.

MongoDB dùng bản binary tạm trong thư mục OpenCode, bind loopback/cổng riêng; test database đã drop và process đã dừng. Log server: `/private/var/folders/00/xpsgrlyj7vdc740lcnss8k8h0000gn/T/opencode/se214-25-mongo-_475i98l/mongod.log`.

Log local (tiền tố `...` bên dưới là `/private/var/folders/00/xpsgrlyj7vdc740lcnss8k8h0000gn`):

- `.../T/opencode/SE214-25-tests.log`: test module liên quan.
- `.../T/opencode/SE214-25-package.log`: package toàn backend.
- `.../T/opencode/SE214-25-mutation.log`: tạm bỏ guard cooldown, 1/3 case fail đúng `expected DISCARDED, was PUBLISHED`; guard đã được khôi phục trước build cuối.

Native smoke **PASS** qua Gateway/Auth/User/Post bằng JAR thật: route quyết định hoạt động; header ADMIN giả bị chặn; tài khoản Admin thật được xác minh qua Auth; approve/replay trả cùng Place, opposite decision 409; worker tự publish bài chờ và reject tự discard; outbox notification đúng tác giả. Kiểm thêm GET guest bị 404 cho bài discarded, owner chỉ nhận OWNER_STATE. Log: `/var/folders/00/xpsgrlyj7vdc740lcnss8k8h0000gn/T/opencode/issue10-native-ino8qczl`. DB/Redis/process do smoke tạo đã dọn.

Kafka broker thật và websocket qua mạng chưa chạy trong smoke này: test chứng minh nguồn outbox, producer retry/ack qua KafkaTemplate và consumer persistence qua MongoDB thật; không tuyên bố đã kiểm toàn tuyến Kafka→notification→browser.

| AC Jira | Kết quả backend local | Giới hạn |
|---|---|---|
| AC1 | PASS: bài chờ không đổi trước quyết định/worker, tích hợp tạo Proposal thật từ #22 và bài chờ từ #26 | Chưa merge hoặc deploy staging |
| AC2 | PASS: một Place, publication giữ privacy, retry/concurrency/recovery có test e2e liên thông | Chưa merge, deploy hoặc UI nghiệm thu |
| AC3 | PASS: DISCARDED + notice outbox, producer retry, consumer dedupe Mongo | Chưa chạy broker/websocket thật toàn tuyến |
| AC4 | PASS: cooldown dựa publishedAt, trước/đúng/sau 30 ngày, discard có retryAt, không tự đăng lại | Tương tự giới hạn vận chuyển notification ở AC3 |

Lệnh có thể chạy lại:

```sh
JAVA_HOME="$(/usr/libexec/java_home -v 17)" \
PATH="$(/usr/libexec/java_home -v 17)/bin:$PATH" \
POST_TEST_POSTGRES_URL=jdbc:postgresql://localhost:5432/postgres \
POST_TEST_POSTGRES_USER=mhoang26ct POST_TEST_POSTGRES_PASSWORD= \
NOTIFICATION_TEST_MONGO_URI=mongodb://127.0.0.1:<isolated-port> \
mvn package

JAVA_HOME="$(/usr/libexec/java_home -v 17)" \
python3 scripts/test_place_linked_posts_native.py --proposal-decisions
```

PostgreSQL tests dùng schema riêng (32/32 tests pass), Mongo tests dùng database `se214_25_test_<uuid>` riêng rồi chỉ dọn dữ liệu do test tạo (3/3 tests pass). Native smoke dùng DB/Redis/process riêng và dọn trong finally. Không cần Docker.

## Migration và rollback

V5 thêm `decided_by`, `discard_reason` và bảng job có PK/FK/check/index; không thay đổi dữ liệu Post legacy hoặc pending. Test migration kiểm DB sạch, legacy và nâng V4→V5 giữ pending privacy/state; job trùng bị constraint chặn.

Môi trường có dữ liệu: pg_dump trước rollout. Khi rollback code, dừng decision writes/processor trước, giữ bảng/cột V5 và job chưa hoàn tất để phiên bản tương thích tiếp tục xử lý. Không thu hẹp/xóa bảng, không reset DB. Nếu rollback tới bản trước #10, cần bảo đảm publication guards của typed Posts còn được giữ. Quyết định đã commit vẫn là nguồn thật khi Kafka/notification gặp lỗi.

## Giới hạn tích hợp

- Đã tích hợp trực tiếp và kiểm chứng luồng liên thông với API tạo Proposal #22 và bài chờ #26 trong bộ test PostgreSQL thật.
- Chưa có UI quản trị hoặc typed frontend cutover trong phạm vi này.
- Rating/attribute summary thuộc các ticket tương ứng; không tuyên bố nghiệm thu Rating khi xuất bản REVIEW.
- Kafka broker thật và websocket qua mạng cần ghi rõ tình trạng kiểm chứng ở kết quả cuối; producer failure/ack được kiểm qua KafkaTemplate, Mongo persistence/uniqueness được chạy thật.
- Notification dedupe dựa ID document trong thời gian document tồn tại. Sau TTL hoặc người dùng xóa notice, replay rất muộn có thể tạo lại cùng ID; không tự thêm hệ thống lưu receipt vô hạn ngoài phạm vi ticket. Websocket có thể nhận cùng ID nhiều lần khi retry.
- Sau khi tạo PR thành công trên GitHub, chuyển Jira sang Done theo quy trình local.
