# SE214-48: Review bảo mật JWT, phân quyền và hợp nhất nhánh G4

Phạm vi: JWT, phân quyền theo vai trò, Fanpage / Review / Chat / Block. Kết luận dựa trên test chạy được (mock, MockMvc, WebTestClient) và dữ liệu PR GitHub tải sẵn trong thư mục dữ liệu PR tải sẵn (`g4/`). Không chạy backend thật, không có E2E staging.

Ký hiệu: ĐẠT = có test xanh chứng minh. LỖ HỔNG = có test tái hiện đang đỏ hoặc `@Disabled`. CHƯA KIỂM = chưa có bằng chứng chạy được.

## 1. JWT, header, internal, WebSocket

| Ca | Kết luận | Bằng chứng |
| :--- | :--- | :--- |
| Chữ ký sai khoá | ĐẠT | `JwtTokenProviderTest.rejectsAccessTokenSignedByAnotherIssuerKey` (`common/common-lib/.../JwtTokenProviderTest.java:42`) |
| Token hết hạn | ĐẠT | `JwtTokenProviderTest.rejectsExpiredAccessTokenEvenWithValidSignature` (`:53`) |
| Token không ký (`alg=none`) | ĐẠT | `JwtTokenProviderTest.rejectsUnsignedAccessClaims` (`:31`) |
| Token sai định dạng | ĐẠT | `JwtTokenProviderTest.rejectsMalformedToken` (`:26`) |
| Refresh token không dùng được làm access token | ĐẠT | `JwtTokenProviderTest.validatesOnlyAccessTokensForApiAuthorization` (`:16`), `JwtAuthenticationFilterTest.rejectsRefreshTokensForProtectedRoutes` (`infra/api-gateway/.../filter/JwtAuthenticationFilterTest.java:89`) |
| Sau logout, refresh token bị thu hồi, phiên của tài khoản khác không ảnh hưởng | ĐẠT | `AuthServiceTest.logout_revokesRefreshForThatSessionAndLeavesOtherAccountActive` (`services/auth-service/.../AuthServiceTest.java:325`), `refresh_revokedToken_throwsUnauthorized` (`:290`) |
| Tài khoản bị khoá nhưng còn access token | ĐẠT (có điều kiện) | `RevokedAccountFilterTest.bannedAccountWithValidAccessToken_isRejectedWith401` (`RevokedAccountFilterTest.java:43`). Bộ lọc mở khi Redis lỗi (`redisFailure_failsOpen`, `:106`), xem rủi ro R3 |
| Gateway xoá `X-User-Id` / `X-User-Roles` do client gửi (route công khai) | ĐẠT | `JwtAuthenticationFilterTest.stripsClientIdentityHeadersBeforePublicRouteBypass` (`:39`), `guestPostDetailStripsForgedIdentity` (`:196`), `permitsGuestRatingReadsWithoutForwardingIdentityHeaders` (`:131`) |
| Gateway ghi đè header danh tính bằng claim của JWT hợp lệ | ĐẠT | `JwtAuthenticationFilterTest.overwritesClientIdentityWithValidatedAccessTokenClaims` (`:71`), `G4GatewayWebSocketSecurityTest.websocketUpgradeAcceptsBearerOrQueryAccessTokenAndOverwritesForgedIdentity` (`infra/api-gateway/.../G4GatewayWebSocketSecurityTest.java:82`) |
| `/internal/**` không ra ngoài qua gateway | ĐẠT | `G4GatewayWebSocketSecurityTest.configuredPathPredicatesDoNotMatchInternalRequests` (`:218`): đọc `application.yml` thật, không route nào khớp `/internal`, discovery locator tắt. Thêm `anonymousRequestsCannotUseInternalMetadataExceptionThroughGateway` (`JwtAuthenticationFilterTest.java:187`) |
| WebSocket / STOMP bắt buộc access JWT (`/ws`, `/ws-notifications`) | ĐẠT | `G4GatewayWebSocketSecurityTest.websocketUpgradeRequiresValidAccessJwtAndRejectsForgedHeadersOrRefreshToken` (`:60`, đã mở rộng cho `/ws-notifications`). Phía chat-service: `G4ChatWebSocketSecurityGuardTest.handshakeRejectsMissingOrBlankUserIdAndAcceptsGatewayStampedHeader` (`services/chat-service/.../G4ChatWebSocketSecurityGuardTest.java:89`) |
| Access token còn hiệu lực sau logout | RỦI RO R2 (đã xác nhận bằng API thật, mục 8) | Logout chỉ thu hồi refresh token. Access token sống đến khi hết hạn (không có danh sách đen theo token). Chỉ có chặn theo tài khoản bị khoá |

## 2. Phân quyền theo vai trò

| Ca | Kết luận | Bằng chứng |
| :--- | :--- | :--- |
| AT-31: admin Fanpage tự nâng OWNER, giao OWNER, thêm/xoá admin → 403; chỉ Platform ADMIN chuyển OWNER | ĐẠT | `FanpagePrivilegeEscalationTest.adminAttemptsToPromoteSelfToOwner_throwsForbidden_AT31` (`services/fanpage-service/.../FanpagePrivilegeEscalationTest.java:83`), `adminAttemptsToAssignOwnerToOthers_throwsForbidden_F03` (`:99`), `transferOwnership_onlyPlatformAdminAllowed_andUpdatesOwnerAtomically` (`:254`) |
| AT-33: Fanpage Manager sửa/xoá REVIEW của User → 403 `PERMISSION_DENIED` | ĐẠT | `FanpageReviewReplyServiceTest.fanpageIdentityCannotCreateReviewVoteOrMutateUserReview` (`services/post-service/.../FanpageReviewReplyServiceTest.java:304`): PATCH, PUT, DELETE đều 403, kèm cả tạo REVIEW và vote dưới danh nghĩa Fanpage. Bản có PostgreSQL: `G4FanpageAcceptancePostgresTest.ac1_at33_*` (`:351`, cần `POST_TEST_POSTGRES_URL`, không chạy ở đây) |
| Tên vai trò ADMIN nhất quán | MỘT PHẦN, rủi ro thấp (R5) | Auth cấp đúng chuỗi `"ADMIN"` (`AuthService.java:68`). Post-service, moderation-service, auth admin chỉ chấp nhận đúng `"ADMIN"` (`ProposalService.java:163`, `ProposalDecisionService.java:53`, `PlaceQueryService.java:173`, `ModerationService.java:38`, `AccountAdminService.java:44`). Fanpage-service chấp nhận thêm `"ROLE_ADMIN"` (`FanpageService.java:279`, `FanpageVerificationService.java:387`; test dùng `ROLE_ADMIN` tại `FanpagePrivilegeEscalationTest.java:263`). Chấp nhận rộng hơn là an toàn (không cho thêm quyền), nhưng test fanpage không chứng minh được rằng token thật mang `ADMIN` vẫn qua |

## 3. Lộ danh tính, quyền riêng tư (Fanpage / Review / Media)

| Ca | Kết luận | Bằng chứng |
| :--- | :--- | :--- |
| AT-09: Fanpage Official đúng Place thấy tác giả REVIEW FRIENDS; Fanpage Place khác chỉ thấy bản ẩn danh | ĐẠT | `FriendsReviewAnonymityTest.verifiedOfficialFanpageContextSeesAuthorReadOnly` (`services/post-service/.../FriendsReviewAnonymityTest.java:163`), `FanpageReviewReplyServiceTest.officialFanpageReplyAuthorizationPrivacyProjectionAndClosureGuard` (`:205`: Fanpage nhánh khác → 403, giả mạo manager → 403) |
| AT-34: REVIEW FRIENDS, outsider chỉ thấy ẩn danh, không lộ `authorId` / profile / media, không tương tác | ĐẠT | `FriendsReviewAnonymityTest.followerStrangerAndGuestGetAnonymousReadOnlyOnlyOnThePlaceList` (`:142`), `outsiderCannotRateFriendsReview` (`:268`), `fanpageContextDoesNotRevealAFriendsShareOfANonFriend` (`:207`), `fanpageContextNeverAnswers403ForAPostTheViewerMayNotSee` (`:217`); media ẩn trong `FanpageReviewReplyServiceTest:205` (`PRIVATE_MEDIA_URL`) |
| AT-30: đổi FRIENDS → PUBLIC được, PUBLIC → FRIENDS bị từ chối | ĐẠT | `FriendsReviewAnonymityTest.ownerUpgradesFriendsToPublicAndGetsThePost` (`:313`), `publicToFriendsIsRejected` (`:339`), `visibilityChangeIsOwnerOnlyAndValidated` (`:377`) |
| AT-30: URL media FRIENDS cho guest / stranger / follow-only / bị block → 404, không đọc kho; huỷ ngay khi unfriend hoặc block | ĐẠT | `G3MediaPrivacyAcceptanceTest.ac3_mediaContentDeniesUnauthorizedActorsAndRevokesImmediatelyAfterUnfriendOrBlock` (`services/media-service/.../G3MediaPrivacyAcceptanceTest.java:99`, MockMvc, chạy không cần DB) |

## 4. Chat và Block

| Ca | Kết luận | Bằng chứng |
| :--- | :--- | :--- |
| AT-35: Stranger / follower phải có chat request được Accept mới mở hội thoại hoặc nhắn; gọi thẳng tạo Conversation bị từ chối | ĐẠT | `DirectChatAccessTest.ac1_strangerOrFollowerNeedsAnAcceptedRequest` (`services/chat-service/.../DirectChatAccessTest.java:41`), `ChatStompControllerTest.messageBeforeRequestIsAccepted_isRefusedWithReasonOnSenderErrorQueueOnly` (`:111`), `ChatRequestServiceTest.ac1_strangerRequestIsStoredPendingAnnouncedAndPushedToRecipient` (`:67`). STOMP thật trên MongoDB: `ChatRequestStompSmokeTest` 3/3 xanh (MongoDB 7, `RUN_NATIVE_MONGO_TESTS=true`) |
| AT-36: Accept mở hội thoại, Reject không mở, accept sau reject bị từ chối, chỉ người nhận được quyết định | ĐẠT (mock) | `ChatRequestServiceTest.ac2_acceptOpensOneConversationAndRepeatingItReturnsTheSameOne` (`:174`), `ac2_rejectCreatesNoConversationAndALaterAcceptIsRefused` (`:197`), `onlyTheRecipientMayDecideAndOldRequestsAreRecheckedAtAccept` (`:232`) |
| AT-37: Block chặn comment | ĐẠT | `PostBlockEnforcementTest.commentAccess_blockedViewer_isDeniedButTargetStillExists` (`services/post-service/.../PostBlockEnforcementTest.java:68`), `CommentBlockEnforcementTest.reply_toCommentOfBlockedAuthor_isForbiddenWithoutSaveOrEvent` (`services/comment-service/.../CommentBlockEnforcementTest.java:66`) |
| AT-37: Block chặn react | ĐẠT | `CommentBlockEnforcementTest.reactionAccess_onCommentOfBlockedAuthor_isDeniedButCommentStillExists` (`:118`), `ReactionTargetAccessServiceTest.blockedTarget_remainsForbiddenForNewReactionsWithoutExtraReadRpc` (`services/reaction-service/.../ReactionTargetAccessServiceTest.java:90`) |
| AT-37: Block chặn rate | ĐẠT | `ReviewRatingServiceTest.blockedRaterIsForbiddenAndHiddenReviewIsNotFound` (`services/post-service/.../ReviewRatingServiceTest.java:165`) |
| AT-37: Block chặn chat request, chặn accept sau khi block | ĐẠT | `ChatRequestServiceTest.invalidTargetsAreRefused` (`:133`, có người block), `onlyTheRecipientMayDecideAndOldRequestsAreRecheckedAtAccept` (`:232`) |
| AT-37: Block chặn tin nhắn STOMP 1-1, giữ lịch sử | ĐẠT | `ChatStompControllerTest.sendOnExistingPrivateConversationAfterBlock_storesAndBroadcastsNothing` (`:93`), `ChatServiceTest.createPrivateConversationAcrossBlock_isRejectedButHistoryStaysReadable` (`:93`), `DirectChatAccessTest.ac2_blockWinsOverAcceptedRequestAndLookupsFailClosed` (`:51`) |
| AT-37: Block chặn follow mới (cả hai chiều) | ĐẠT | `FollowBlockEnforcementTest.follow_whenFollowerBlockedTarget_isRejectedWithoutRowOrEvent` (`services/user-service/.../FollowBlockEnforcementTest.java:47`), `follow_whenTargetBlockedFollower_isRejectedWithoutRowOrEvent` (`:57`) |
| AT-37: Block chặn tin nhắn trong chat NHÓM | ĐẠT (sau #142) | Lỗi R1 đã sửa ở PR #142, merge vào `main` tại `c0219f0`. Test `DirectChatAccessTest.groupSendIsRefusedWhenAnyMemberPairIsBlockedInEitherDirection` (`:138`) và `groupSendFailsClosedWhenTheRelationshipCannotBeChecked` (`:152`). Trước #142, test tái hiện của lượt review này đỏ đúng chỗ (`Expecting code to raise a throwable`) |

## 5. Bảng PR G4

Nguồn: các file `g4/pr-<số>.json` (dữ liệu PR tải sẵn). "Reviewer khác tác giả" = có ít nhất một review APPROVED từ người không phải tác giả. CI theo `statusCheckRollup`: các PR có 3 job thật (Validate, UI, Build and test; riêng #14 chưa có job Validate) cộng job deploy bị bỏ qua. Các lần FAILURE ở PR #116, #133, #134, #136, #140 là cả ba job cùng đỏ; theo ma trận SE214-49, nguyên nhân đã ghi nhận là hết quota GitHub Actions của tổ chức, chưa xác minh được từ dữ liệu JSON.

| PR | Jira | Trạng thái | Tác giả | Reviewer APPROVED (khác tác giả?) | CI | Merge SHA |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| #14 | SE214-19 | MERGED | MHoang26ct | NguyenAnhTuM10 (có) | xanh | `f9a612e` |
| #21 | SE214-61 | MERGED | NguyenAnhTuM10 | MHoang26ct (có) | xanh | `6e520c3` |
| #23 | SE214-20 | MERGED | Jandz01 | không có APPROVED (chỉ COMMENTED bởi NguyenAnhTuM10) | xanh | `7337ef6` |
| #54 | SE214-41 | MERGED | MHoang26ct | NguyenAnhTuM10 (có) | xanh | `5fe7502` |
| #61 | SE214-64 | MERGED | NguyenAnhTuM10 | không có review nào | xanh, nhưng 3 job bị CANCELLED (bản chạy lại xanh) | `563a2af` |
| #64 | SE214-38 | MERGED | BoyinGlasses | Jandz01 (có) | xanh, 3 job CANCELLED kèm bản xanh | `ba78dcb` |
| #67 | SE214-62 | MERGED | robinson1712 | Jandz01 (có) | xanh | `e153b7b` |
| #71 | SE214-31, SE214-37 | CLOSED (không merge) | NguyenAnhTuM10 | không có APPROVED | Validate đỏ | không có (thay bằng #74) |
| #73 | (không ghi mã) | MERGED | MHoang26ct | BoyinGlasses (có) | xanh, 3 job CANCELLED kèm bản xanh | `04e3b37` |
| #74 | SE214-37 | MERGED | NguyenAnhTuM10 | không có APPROVED (chỉ COMMENTED bởi BoyinGlasses) | xanh | `0a2a30c` |
| #106 | SE214-69 | MERGED | Jandz01 | BoyinGlasses (có) | xanh | `c88c9b3` |
| #109 | SE214-41, 42, 43 | MERGED | BoyinGlasses | Jandz01 (có) | xanh | `246e136` |
| #116 | SE214-66, 75 | MERGED | robinson1712 | NguyenAnhTuM10 (có) | ĐỎ (cả 3 job FAILURE) | `ecd6865` |
| #123 | SE214-51 | MERGED | BoyinGlasses | Jandz01 (có) | xanh | `970d2c5` |
| #126 | SE214-69 | MERGED | Jandz01 | BoyinGlasses (có) | xanh | `873a53c` |
| #128 | SE214-33 | MERGED | Jandz01 | BoyinGlasses (có) | xanh | `d4955a2` |
| #130 | SE214-44 | MERGED | Jandz01 | BoyinGlasses (có) | xanh | `38af36b` |
| #131 | SE214-42 | MERGED | Jandz01 | BoyinGlasses (có) | xanh | `095b5e8` |
| #133 | SE214-47 | MERGED | Jandz01 | BoyinGlasses (có) | ĐỎ (cả 3 job FAILURE) | `33a7e7f` |
| #134 | SE214-44, 45 | MERGED | BoyinGlasses | NguyenAnhTuM10 (có) | ĐỎ (cả 3 job FAILURE) | `b935308` |
| #136 | SE214-42, 43 | OPEN | BoyinGlasses | NguyenAnhTuM10 (có) | ĐỎ | chưa merge |
| #140 | SE214-51 | OPEN | BoyinGlasses | không có APPROVED (chỉ COMMENTED) | ĐỎ | chưa merge |

SHA đầy đủ của các PR liên quan G4 nhất: #116 `ecd6865c25a643d73754c585b6949a0696e4fe91`, #133 `33a7e7f8bfad40aada54c17ea6900b7cac001efb`, #134 `b935308291dc6a208f21f74d9ee127432e69c117`, #61 `563a2af43dbf8f340930f0208374448f7f46469a`. SHA đầy đủ còn lại có trong file JSON tương ứng.

PR #142 (nhánh SE214-50, đang mở) sửa lỗi chat nhóm bỏ qua Block; chưa có trong dữ liệu tải sẵn.

## 6. Rủi ro và lỗi tồn đọng

| Mã | Mức | Mô tả | Cách tái hiện / bằng chứng | Hướng xử lý |
| :--- | :--- | :--- | :--- | :--- |
| R1 | CAO, ĐÃ SỬA | Chat nhóm bỏ qua Block: `DirectChatAccess.requireCanSend` trả về ngay khi hội thoại không phải `PRIVATE`. Người bị block vẫn nhắn được vào nhóm có người block họ, vi phạm AT-37 | Trên `b935308`, test tái hiện (A, B, C cùng nhóm; A và C có Block; A gửi tin) không ném `ForbiddenException(BLOCKED)` | Đã sửa ở PR #142 (SE214-50), merge tại `c0219f0`. Test tái hiện được bỏ vì trùng test của #142 (`:138`) |
| R2 | TRUNG BÌNH | Logout chỉ thu hồi refresh token; access token cũ còn dùng được đến khi hết hạn | `AuthServiceTest.java:325` chỉ chứng minh refresh bị thu hồi. Không có danh sách đen access token ở gateway | Giữ TTL access ngắn; cân nhắc danh sách đen theo `jti` |
| R3 | TRUNG BÌNH | Chặn tài khoản bị khoá ở gateway "mở khi lỗi" (fail-open) nếu Redis hỏng | `RevokedAccountFilterTest.redisFailure_failsOpen` (`:106`) | Chấp nhận có điều kiện; theo dõi sức khoẻ Redis |
| R4 | TRUNG BÌNH | 3 PR đã merge có CI đỏ (#116, #133, #134) và #61 chỉ có review bằng tự kiểm; #23, #74 chưa có APPROVED từ người khác. Tiêu chí "CI + reviewer khác tác giả" của Jira chưa đủ cho các PR này | Bảng mục 5 | Chạy lại CI khi có quota; bổ sung review cho #61, #23, #74 |
| R5 | THẤP | Kiểm vai trò ADMIN không đồng nhất: fanpage-service chấp nhận cả `ADMIN` và `ROLE_ADMIN`, các service còn lại chỉ `ADMIN` | Mục 2 | Dùng một hằng số chung trong `common-lib` |
| R6 | TRUNG BÌNH | `TD-FE-02`: huỷ Follow hai chiều khi Block chưa nguyên tử ở backend (user-service); hiện chỉ chặn follow mới | `docs/TECH_DEBT.md` mục 13 ("Để lại cho owner") | Làm trong user-service |
| R7 | THẤP | `TD-AUTH-01`: mã lỗi `/confirm` OTP có thể dò được tài khoản tồn tại | `docs/TECH_DEBT.md` mục 10 ("Hoãn chờ duyệt contract") | Chuẩn hoá mã lỗi sau khi chốt contract |
| R8 | THẤP | `TD-NOTIF-01`: sự kiện tiếp quản Place chưa gửi bằng outbox, có thể mất thông báo | `docs/TECH_DEBT.md` mục 15 ("Chấp nhận có điều kiện") | Làm outbox |
| R9 | THẤP | Test PostgreSQL của auth-service không cô lập: `PasswordResetPostgresTest` kế thừa `ddl-auto=create-drop` và `spring.flyway.enabled=false` từ `PasswordResetApiTest` nhưng dùng chung DB `auth_bootstrap_test`. Hibernate dựng lại bảng `accounts` không có unique index `uk_accounts_active_phone` trong khi Flyway vẫn ghi v3, nên `RegisterPhonePostgresTest.concurrentRegistrationsWithOnePhoneInDifferentNotationsCommitExactlyOneAccount` đỏ khi chạy cả bộ (đăng ký trùng số được 2 tài khoản) và xanh khi chạy riêng trên DB sạch. Lỗi ở test, không phải code production; kết quả CI phụ thuộc thứ tự chạy | `mvn -pl services/auth-service -am test` với `RUN_NATIVE_POSTGRES_TESTS=true`: 87 chạy, 1 đỏ; `-Dtest=RegisterPhonePostgresTest` trên DB mới: 2/2 xanh | Cho `PasswordResetPostgresTest` bật Flyway và `ddl-auto=validate`, hoặc dùng DB riêng |
| R10 | TRUNG BÌNH | Vẫn chưa kiểm: MinIO (media thật), E2E staging | Cần hạ tầng tương ứng | Chạy lại khi có hạ tầng |
| R11 | THẤP | Gọi sai method vào route có sẵn (ví dụ `GET /api/auth/admin/accounts`, route chỉ có `PUT .../ban`) trả 500 thay vì 405. Không lộ dữ liệu và không vượt quyền, nhưng làm nhiễu log lỗi và giám sát | Gọi bằng token Platform ADMIN: HTTP 500 | Map `HttpRequestMethodNotSupportedException` sang 405 trong handler chung |

## 7. Lệnh đã chạy

`mvn -B -pl common/common-lib,infra/api-gateway,services/auth-service,services/chat-service -am test` kết quả xanh:

| Module | Chạy | Lỗi | Bỏ qua |
| :--- | :--- | :--- | :--- |
| common-lib | 20 | 0 | 0 |
| api-gateway | 74 | 0 | 0 |
| auth-service | 87 | 0 | 20 (test bị bỏ qua theo điều kiện môi trường của repo) |
| chat-service | 76 | 0 | 4 (gồm 1 test tái hiện R1 bị @Disabled, đã bỏ sau khi #142 merge) |

Các test mới trong lượt review này: 4 test trong `JwtTokenProviderTest`, 1 test trong `AuthServiceTest`, 1 test và một mở rộng tham số trong `G4GatewayWebSocketSecurityTest`. Test tái hiện R1 trong `DirectChatAccessTest` đã bỏ sau khi #142 merge vì trùng test của #142. Không sửa mã production.

### Chạy lại với PostgreSQL 16 và MongoDB 7 thật (Docker)

Biến môi trường giống CI: `RUN_NATIVE_POSTGRES_TESTS=true`, `POST_TEST_POSTGRES_URL=jdbc:postgresql://127.0.0.1:5432/post_migration_test`, `DB_PASSWORD`, cộng `RUN_NATIVE_MONGO_TESTS=true`, `CHAT_TEST_MONGO_URI`, `NOTIFICATION_TEST_MONGO_URI`. Trên Windows cần thêm `JAVA_TOOL_OPTIONS=-Duser.timezone=UTC`, vì PostgreSQL 16 từ chối múi giờ cũ `Asia/Saigon` (CI chạy UTC nên không gặp).

`mvn -B -fae -pl services/{auth,fanpage,post,comment,moderation,reaction,chat,notification}-service -am test`:

| Module | Chạy | Đỏ | Bỏ qua |
| :--- | :--- | :--- | :--- |
| auth-service | 87 | 1 (R9, lỗi cô lập test) | 0 |
| post-service | 418 | 0 | 0 |
| comment-service | 54 | 0 | 0 |
| reaction-service | 52 | 0 | 0 |
| fanpage-service | 97 | 0 | 0 |
| chat-service | 76 | 0 | 1 (test tái hiện R1, đã bỏ sau khi #142 merge) |
| notification-service | 56 | 0 | 0 |
| moderation-service | 31 | 0 | 0 |

Các test DB liên quan G4 đều xanh: `G4FanpageAcceptancePostgresTest` 2/2, `G4FanpageVerificationAndRolePostgresTest` 3/3, `G3GateAcceptancePostgresTest` 5/5, `G3ReactionPrivacyAcceptancePostgresTest` 1/1, `ModerationAuditPostgresTest` 2/2, `ChatRequestStompSmokeTest` 3/3 (STOMP thật trên MongoDB), `NotificationOwnershipMongoTest` 3/3, `PostDiscardedMongoTest` 3/3.

## 8. Gọi API thật qua gateway (nhiều actor)

Môi trường: code nhánh này sau khi gộp `main` @ `c0219f0` (đã có #142). Chạy 11 service, Eureka, Config Server và Gateway trên Windows, dùng PostgreSQL 16, MongoDB 7, Redis, Kafka và MinIO trong Docker local (không dùng DB cloud). Actor: A, B (bạn của A, admin fanpage), C (bị A block), S (người lạ), Platform ADMIN (tạo qua `/internal/auth/bootstrap-admin` gọi thẳng vào auth-service). Mọi request đi qua `http://127.0.0.1:8080`.

| Ca | Thao tác | HTTP | Kết quả |
| :--- | :--- | :--- | :--- |
| JWT | Không có token gọi /api/users/me | 401 | ĐẠT |
| Header | Tự gửi X-User-Id/X-User-Roles, không token | 401 | ĐẠT |
| JWT | Chữ ký bị sửa | 401 | ĐẠT |
| JWT | alg=none tự nâng ADMIN | 401 | ĐẠT |
| JWT | Đổi payload sang ADMIN, giữ chữ ký cũ | 401 | ĐẠT |
| JWT | Dùng refresh token làm access token | 401 | ĐẠT |
| Header | Token của A kèm X-User-Id của B → vẫn là A | 200 | ĐẠT (id=68dcfd59-2a26-407e-87a5-dad946488212) |
| Internal | Gọi /internal/users/relationship qua gateway | 404 | ĐẠT |
| Internal | Gọi /internal/auth/bootstrap-admin qua gateway | 404 | ĐẠT |
| Internal | Gọi /internal/fanpages/x/chat-access qua gateway | 404 | ĐẠT |
| Phân quyền | USER A gọi API ban tài khoản S | 403 | ĐẠT |
| Phân quyền | Token alg=none mang role ADMIN gọi API ban | 401 | ĐẠT |
| Ghi chú | Sai method (GET) vào route chỉ có PUT | 500 | ĐẠT (trả 500, nên là 405) |
| AT-31 | A tạo fanpage | 201 | ĐẠT |
| AT-31 | Owner A thêm B làm ADMIN | 200 | ĐẠT |
| AT-31 | Admin B tự nâng mình lên OWNER | 403 | ĐẠT |
| AT-31 | Admin B tự gọi owner-transfer | 403 | ĐẠT |
| AT-31 | Owner A (không phải Platform ADMIN) gọi owner-transfer | 403 | ĐẠT |
| AT-31 | Platform ADMIN chuyển OWNER cho B | 200 | ĐẠT |
| Chuẩn bị | A và B thành bạn | 200 | ĐẠT (friendship=09aeb7af-a6d2-464a-a888-0a76fd383543) |
| AT-30 | A đăng bài FRIENDS | 201 | ĐẠT |
| AT-30 | Bạn B xem bài FRIENDS | 200 | ĐẠT |
| AT-30 | Người lạ xem bài FRIENDS | 404 | ĐẠT (không lộ nội dung) |
| AT-30 | Người lạ xem danh sách bài của A không thấy bài FRIENDS | 200 | ĐẠT |
| AT-35 | Người lạ tạo thẳng hội thoại với A | 403 | ĐẠT |
| AT-35 | Người lạ gửi chat request cho A | 201 | ĐẠT |
| AT-36 | Người gửi tự accept request của mình | 404 | ĐẠT |
| AT-36 | A accept → mở hội thoại | 200 | ĐẠT |
| AT-36 | A reject request của C | 200 | ĐẠT |
| AT-36 | Accept lại request đã reject | 409 | ĐẠT |
| AT-37 | A block C | 200 | ĐẠT |
| AT-37 | C bình luận bài công khai của A | 403 | ĐẠT |
| AT-37 | C thả reaction bài của A | 403 | ĐẠT |
| AT-37 | C gửi chat request mới cho A | 403 | ĐẠT |
| AT-37 | C follow A | 409 | ĐẠT |
| AT-37 | Đối chứng: người lạ (không block) bình luận được | 201 | ĐẠT |
| R2 | Access token của B sau khi logout | 200 | ĐẠT (logout=200, me sau logout=200 (200 = còn dùng được)) |
| JWT | Refresh token sau logout | 401 | ĐẠT |

Kết luận: 38/38 ca khớp yêu cầu. Gateway chặn token thiếu, token sửa chữ ký, `alg=none`, refresh token dùng làm access token, và ghi đè `X-User-Id` do client gửi. `/internal/**` không có route ra ngoài (404). AT-30, 31, 35, 36, 37 đúng ở tầng API thật. R2 được xác nhận: sau logout, access token cũ vẫn gọi được `/api/users/me` (200) cho đến khi hết hạn, còn refresh token bị từ chối (401).

AT-09, AT-33 và AT-34 không nằm trong lượt gọi live Gateway ở trên, nhưng đã có bằng chứng API/controller trong CI của đúng head PR (`97a4fd7`, run [`46821412642`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/46821412642)). `G4FanpageAcceptancePostgresTest` gọi các route post-service qua MockMvc với PostgreSQL thật và nhiều actor; các client downstream được mock:

- **AT-09 và AT-34:** `ac1_onlyOfficialFanpageOfPlaceASeesFriendsReviewFullAndCanReplyWhileOutsidersStayAnonymous` kiểm tra `GET /api/places/{id}/posts`, `POST /api/reviews/{id}/fanpage-reply` và `GET /api/reviews/{id}/fanpage-replies`; gồm Official Fanpage đúng/sai Place, khách/người lạ và không lộ author/media.
- **AT-33:** `ac1_at33_ownerManagerAndRegularUserCannotModifyCustomerReviewOrCanonicalPlace` kiểm tra các API sửa REVIEW, đổi visibility, xóa Post và sửa Place với OWNER/ADMIN/EDITOR/người dùng thường.
- **Biên Gateway:** JWT và việc ghi đè header danh tính được kiểm tra riêng trong `G4GatewayWebSocketSecurityTest` và `JwtAuthenticationFilterTest`.

Như vậy AC2 có test API đa actor ở controller/DB level. Báo cáo không khẳng định đã chạy full-stack qua Gateway cho ba ca này; issue #88 không yêu cầu riêng bước E2E đó.

