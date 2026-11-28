# Báo cáo nghiệm thu Cổng G4 — Kiểm thử Fanpage và nhắn tin (SE214-47 / Issue #87)

## 1. Thông tin chung

| Mục | Giá trị |
| --- | --- |
| **Jira / GitHub Issue** | [SE214-47](https://edison001002019.atlassian.net/browse/SE214-47) · Issue `#87` (giữ **OPEN** qua `Refs #87` do phụ thuộc UI `#83` và `#85` chưa đóng) |
| **Cổng / Sprint** | Cổng **G4** · Sprint 3 |
| **Người thực hiện** | Tiến Sơn (`@Jandz01`) |
| **Base commit (`main`)** | Nhánh tạo từ `38af36b` (sau khi merge `#131` / `SE214-42` Backend Fanpage & `#130` / `SE214-44` Backend Chat); PR merge ref chạy trên `main` mới nhất (`69d4122`, đã gồm PR `#132` / `SE214-40`) |
| **Trạng thái nghiệm thu tổng thể** | **PARTIAL (Gateway, Fanpage PG, Post PG, Chat Guard PASS — Chat Live STOMP `2aa1d81` chờ re-run CI do quota Actions org — Frontend UI `#83` & `#85` BLOCKED)** |

## 2. Trạng thái phụ thuộc đầu vào Cổng G4

| Phụ thuộc | Nội dung | Trạng thái | Ghi chú |
| --- | --- | --- | --- |
| `#82` (`SE214-42`) | Backend Fanpage xác minh 1:1, OWNER/Admin guard, Self-declared profile, Reply REVIEW | **DONE (CLOSED)** | Đã merge qua PR `#131` |
| `#84` (`SE214-44`) | Backend Chat trực tiếp, chat-request, Block, Fanpage chat, STOMP inbound guard | **DONE (CLOSED)** | Đã merge qua PR `#130` |
| `#83` (`SE214-43`) | Frontend Fanpage xác minh, quản trị và hồ sơ tự khai báo | **OPEN / BLOCKED** | Chưa merge hoàn chỉnh lên `main` — giữ `#87` mở |
| `#85` (`SE214-45`) | Frontend nhắn tin thời gian thực & Chat request | **OPEN / BLOCKED** | Chưa merge hoàn chỉnh lên `main` — giữ `#87` mở |

> **Nguyên tắc nghiệm thu (AC3):** Chỉ kết luận **PASS** cho các hạng mục đã chạy và xác nhận xanh trực tiếp trên CI; phân tách minh bạch giữa phần thực thi trên PostgreSQL 18.7 thật (`post-service`, `fanpage-service`), phần HTTP + WebSocket STOMP 1.2 thật qua TCP với lớp lưu trữ Mongo/Redis/Kafka giả lập in-memory trên CI (`G4ChatStompLiveAcceptanceTest`), và kiểm thử MongoDB/staging thật (`ChatRequestStompSmokeTest` với `RUN_NATIVE_MONGO_TESTS=true`) cùng E2E giao diện `#83`/`#85` sẽ bổ sung khi chốt toàn bộ Cổng G4. **Chưa** kết luận Chat P0 / Fanpage full-stack PASS cho đến khi mở lại quota Actions xác nhận CI xanh 3/3, hoàn tất `#83` & `#85` và chạy smoke tích hợp đầy đủ.

## 3. Bộ test nghiệm thu G4 được bổ sung (0 chỉnh sửa mã nguồn production)

1. `infra/api-gateway/src/test/java/com/socialapp/gateway/G4GatewayWebSocketSecurityTest.java`
   - Kiểm tra JWT trên WebSocket upgrade (`/ws/websocket`, `/ws/info`), từ chối thiếu JWT/refresh token/header `X-User-Id` giả mạo, ghi đè identity chuẩn khi hợp lệ, kiểm tra route `/api/pages/**`, `/api/fanpage-verifications/**`, `/api/reviews/**`, `/api/chat/**`, `/ws/**`, xác nhận không lộ `/internal/**` và cấu hình CORS chặt (`X-Fanpage-Id`, `Idempotency-Key`, chặn `*`).
2. `services/fanpage-service/src/test/java/com/socialapp/fanpage/service/G4FanpageVerificationAndRolePostgresTest.java`
   - Chạy trên PostgreSQL thật (schema cô lập): chỉ `OWNER` mới được nộp hồ sơ xác minh, kiểm tra bằng chứng bắt buộc BR-15 (`SPACE` + `MENU` cho Café), duyệt 1:1 Official Fanpage và đánh dấu `CONFLICT` + trả `409` cho hồ sơ thứ 2 cùng `Place` (**AT-31, AT-32**), chống leo thang `OWNER`, chuyển giao `OWNER` chỉ qua Platform `ADMIN`, khóa xác minh trên `Place` đã `PERMANENTLY_CLOSED`/`RELOCATED` (**AT-48**), và bảo vệ hồ sơ tự khai báo (`PUT /api/pages/{id}/place-profile`).
3. `services/post-service/src/test/java/com/socialapp/post/service/G4FanpageAcceptancePostgresTest.java`
   - Chạy trên PostgreSQL thật (Flyway V1–V7): kiểm tra đa actor (`OWNER_A`, `ADMIN_A`, `EDITOR_A`, `OWNER_PENDING`, `OWNER_B` có quan hệ bạn bè cá nhân với tác giả, `REGULAR_USER`, Guest/Stranger) trên `REVIEW FRIENDS` và `SHARE FRIENDS`, `POST /api/reviews/{id}/fanpage-reply` idempotent, `GET /api/reviews/{id}/fanpage-replies`, bảo vệ ẩn danh zero-leak (**AT-09, AT-34**), chặn sửa/đổi quyền riêng tư/xóa `REVIEW` khách hàng & chặn sửa trường chuẩn `Place` (**AT-33**), tách bạch danh tính cá nhân vs danh tính Fanpage, và chặn phản hồi trên `Place` `PERMANENTLY_CLOSED` (**AT-48**).
4. `services/chat-service/src/test/java/com/socialapp/chat/security/G4ChatWebSocketSecurityGuardTest.java`
   - Kiểm tra `UserHandshakeInterceptor` (chặn thiếu/rỗng `X-User-Id`), `ChatStompInboundGuard` (chặn `CONNECT` chưa xác thực, chặn `SUBSCRIBE` trùng hoặc chéo user `/user/<other>/queue/...` và `/topic/...`, chặn sai đích `SEND`, chặn frame > 64KB, giới hạn kết nối/rate-limit và giải phóng slot khi `SessionDisconnectEvent`), và `ChatStompController` từ chối user bị block hoặc cựu quản trị viên Fanpage trước khi lưu DB/broadcast, trả lỗi cấu trúc trên `/user/queue/errors` kèm `clientMessageId`.
5. `services/chat-service/src/test/java/com/socialapp/chat/G4ChatStompLiveAcceptanceTest.java`
   - Chạy `@SpringBootTest(RANDOM_PORT)` qua container HTTP + WebSocket STOMP 1.2 thật trên TCP (0 skipped trên CI), đồng thời loại trừ auto-configuration MongoDB/Redis/Kafka và giả lập repository in-memory (`ConcurrentHashMap` / `CopyOnWriteArrayList` qua `@MockBean`) — khác với `ChatRequestStompSmokeTest` chạy MongoDB thật (đang skip trên CI khi chưa bật `RUN_NATIVE_MONGO_TESTS=true`). Phạm vi kiểm chứng: trao đổi tin nhắn bạn bè không rò rỉ sang observer + reconnect không nhân đôi tin nhắn; người lạ/follower bị chặn DM trực tiếp (`403 CHAT_REQUEST_REQUIRED`), chu trình request → idempotent retry → reject (0 hội thoại) → retry → accept → nhắn STOMP 2 chiều (**AT-35**); Official Fanpage chat ẩn `actingUserId` và thu hồi quyền quản trị viên lập tức; Block 2 chiều chặn cả 2 hướng gửi STOMP mà vẫn giữ lịch sử (**AT-36, AT-37**); chặn handshake thiếu `X-User-Id` và chặn subscribe trái phép trên broker thật.

## 4. Ma trận kiểm thử theo Acceptance Criteria (AT-09, AT-31–37, AT-48)

| Mã AT | Yêu cầu SRS v1.4 | Phạm vi Backend / STOMP (CI) | Phạm vi UI (`#83`, `#85`) & Mongo thật | Bằng chứng kiểm thử |
| --- | --- | --- | --- | --- |
| **AT-09** | `REVIEW FRIENDS` ẩn danh cho khách/người lạ, không rò rỉ danh tính & ảnh riêng tư | **PASS** (PG thật) | Chờ `#83` | `G4FanpageAcceptancePostgresTest` |
| **AT-31** | Chỉ `OWNER` gửi xác minh, chống leo thang `OWNER`, chỉ Platform `ADMIN` chuyển `OWNER` | **PASS** (PG thật) | Chờ `#83` | `G4FanpageVerificationAndRolePostgresTest` |
| **AT-32** | Tối đa 1 Official Fanpage trên mỗi `Place`, hồ sơ xung đột bị gắn `CONFLICT` (`409`) | **PASS** (PG thật) | Chờ `#83` | `G4FanpageVerificationAndRolePostgresTest` |
| **AT-33** | Fanpage/Manager không sửa/ẩn/xóa `REVIEW` khách hàng & không sửa trường chuẩn `Place`; tách danh tính cá nhân vs Fanpage | **PASS** (PG thật) | Chờ `#83` | `G4FanpageAcceptancePostgresTest` |
| **AT-34** | Chỉ Official Fanpage của đúng `Place` xem đầy đủ tác giả `REVIEW FRIENDS` và đăng phản hồi chính thức + cập nhật hồ sơ tự khai báo | **PASS** (PG thật) | Chờ `#83` | `G4FanpageAcceptancePostgresTest`, `G4FanpageVerificationAndRolePostgresTest` |
| **AT-35** | Người lạ / follower phải qua Chat request (idempotent retry, reject không mở hội thoại, retry sau reject, accept mới mở DM); Official Fanpage dùng danh tính Fanpage | **PENDING_RERUN** (đã sửa 1 dòng echo tại `2aa1d81`, chờ re-run CI khi mở quota Actions org; `ChatWebSocketStompIntegrationTest` 5/5 PASS trên `main`) | Chờ `#85` & MongoDB thật (`RUN_NATIVE_MONGO_TESTS=true`) | `G4ChatStompLiveAcceptanceTest`, `G4ChatWebSocketSecurityGuardTest` |
| **AT-36 / AT-37** | Block 2 chiều chặn gửi tin & yêu cầu mới ngay lập tức nhưng giữ nguyên lịch sử; chặn handshake không có identity & subscribe trái phép | **PASS** (STOMP TCP + in-memory repo; Gateway & Guard) | Chờ `#85` & MongoDB thật (`RUN_NATIVE_MONGO_TESTS=true`) | `G4ChatStompLiveAcceptanceTest`, `G4ChatWebSocketSecurityGuardTest`, `G4GatewayWebSocketSecurityTest` |
| **AT-48** | `Place` `PERMANENTLY_CLOSED` / `RELOCATED` chặn xác minh Fanpage mới và chặn phản hồi Fanpage mới (`409 PLACE_CLOSED`) | **PASS** (PG thật) | Chờ `#83` | `G4FanpageVerificationAndRolePostgresTest`, `G4FanpageAcceptancePostgresTest` |

## 5. Kết quả CI và môi trường kiểm chứng

- **CI Run đã chạy thực tế trên GitHub Actions (`d700ddb`):** [Run `45992368739`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45992368739)
  - `Validate PR workflow`: **PASS**
  - `Test and build native Next.js UI`: **PASS**
  - `Build and test` (PostgreSQL 18.7 thật + WebSocket STOMP 1.2 thật):
    - `com.socialapp.gateway.G4GatewayWebSocketSecurityTest`: **10/10 PASS**, 0 skipped (2.987 s)
    - `com.socialapp.post.service.G4FanpageAcceptancePostgresTest`: **2/2 PASS**, 0 skipped (1.745 s) — toàn module `post-service` **401/401 PASS**
    - `com.socialapp.fanpage.service.G4FanpageVerificationAndRolePostgresTest`: **3/3 PASS**, 0 skipped (3.878 s) — toàn module `fanpage-service` **92/92 PASS**
    - `com.socialapp.chat.security.G4ChatWebSocketSecurityGuardTest`: **3/3 PASS**, 0 skipped (0.079 s)
    - `com.socialapp.chat.G4ChatStompLiveAcceptanceTest`: **2/3 PASS**, 1 fail (thiếu 1 dòng `poll` frame echo của chính người gửi ở dòng 270 trước khi đọc tin phản hồi; đã sửa ở commit `2aa1d81`)
- **Trạng thái chạy lại CI cho bản sửa cuối (`2aa1d81`):** [Run `45993505512`](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/45993505512) bị GitHub chặn trước khi khởi động runner do tổ chức `Social-media-sharing-location` chạm hạn mức phút chạy / `Billing & plans` của GitHub Actions (`The job was not started because recent account payments have failed or your spending limit needs to be increased`). Cần mở lại quota/spending limit của org rồi re-run CI để xác nhận 3/3 xanh trên head mới nhất trước khi merge PR `#133`.
- **Hạng mục còn chặn đóng `#87` (`SE214-47`):**
  - Mở lại quota GitHub Actions của org và xác nhận CI xanh 3/3 cho PR `#133`.
  - Issue `#83` (`SE214-43` — Frontend Fanpage) chưa merge xong.
  - Issue `#85` (`SE214-45` — Frontend Chat real-time) chưa merge xong.
  - Sau khi `#83` và `#85` được merge lên `main`, thực hiện bước nghiệm thu bổ sung trên giao diện thật + backend thật và cập nhật trạng thái cuối cùng để đóng `#87`.
