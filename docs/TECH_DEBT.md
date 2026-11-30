# Kế hoạch và Danh mục nợ kỹ thuật (Technical Debt Backlog)

Tài liệu này tổng hợp toàn bộ các hạng mục nợ kỹ thuật, các điểm tối ưu hóa hiệu năng, và các góp ý non-blocking từ các đợt code review của toàn bộ các Pull Request (từ PR #14 đến PR #73).

---

## 1. Bảng tổng hợp nợ kỹ thuật (Overview Matrix)

| Mã ID | Phân hệ / Module | Nguồn / PR gốc | Reviewer | Mức độ | Trạng thái | Tóm tắt hạng mục |
| :--- | :--- | :--- | :--- | :---: | :--- | :--- |
| **`TD-GW-01`** | `infra/no-docker` | PR #68 (SE214-39) | `@Jandz01` | Thấp | **Đã xử lý** | Đồng bộ hạn mức Rate Limit trong `env.example.ps1` khớp với `application.yml` |
| **`TD-GW-02`** | `infra/api-gateway` | PR #68 (SE214-39) | `@Jandz01` | Thấp | **Đã xử lý** | Fallback `X-Trace-Id` an toàn cho response lỗi và 404 Unmatched Route |
| **`TD-GW-03`** | `docs` | PR #68 (SE214-39) | `@Jandz01` | Thấp | **Đã xử lý** | Cập nhật số đếm gateway theo CI mới nhất trong `docs/SE214-39-nghiem-thu.md` |
| **`TD-FP-01`** | `fanpage-service` | PR #54 (SE214-41) | `@NguyenAnhTuM10` | Trung bình | **Đã xử lý** | Bổ sung khóa cạnh tranh (Advisory Lock) cho nhánh Reject hồ sơ Fanpage |
| **`TD-POST-01`** | `services/post-service` | PR #27 (SE214-26) | `@NguyenAnhTuM10` | Trung bình | **Đã xử lý** | Tách gọi Feign client (`accounts`, `media`) ra ngoài transaction khi tạo bài |
| **`TD-POST-02`** | `services/post-service` | PR #19, #58 | `@NguyenAnhTuM10` | Thấp | Hoãn (chờ đo p95) | Đo p95 trên seed lớn và thiết kế index khớp query folded của `PlaceReadRepository` |
| **`TD-POST-03`** | `services/post-service` | PR #22 (SE214-22) | `@NguyenAnhTuM10` | Thấp | **Đã xử lý trước đó** | `ProposalService.details()` đã dùng batch query `WHERE proposal_id IN (:ids)` từ PR #22 |
| **`TD-POST-04`** | `services/post-service` | PR #63 (SE214-31) | `@Jandz01` | Thấp | Còn nợ sau PR #63 | Xử lý việc `summaryVersion` giảm khi xóa cứng REVIEW |
| **`TD-POST-05`** | `services/post-service` | PR #60 (SE214-27) | `@Jandz01` | Thấp | Để lại cho owner | Trả đủ các trường typed (`postType`, `version`, `placeId`,...) trong API danh sách bài |
| **`TD-AUTH-01`** | `services/auth-service` | PR #23 (SE214-20) | `@NguyenAnhTuM10` | Thấp | Hoãn (chờ duyệt contract) | Chống dò tài khoản ở `/confirm` OTP mà vẫn khớp status/message và UI đã chốt |
| **`TD-AUTH-02`** | `services/auth-service` | PR #14 | `@NguyenAnhTuM10` | Thấp | **Đã xử lý** | Tham số hóa unit test refresh token cho toàn bộ trạng thái tài khoản non-ACTIVE |
| **`TD-FE-01`** | `frontend-web` | PR #14 | `@NguyenAnhTuM10` | Thấp | **Đã xử lý** | Không tự đăng xuất khi gặp 403 tạm thời và bổ sung exponential backoff khi refresh |
| **`TD-FE-02`** | `services/user-service` | PR #64 (SE214-38) | `@NguyenAnhTuM10` | Thấp | Để lại cho owner | Bổ sung tự động hủy quan hệ Follow hai chiều khi thực hiện Block ở Backend |
| **`TD-REACTION-01`** | `services/reaction-service` | PR #122 (SE214-76) | `@NguyenAnhTuM10` | Thấp | Hoãn (chờ batch access RPC) | Thay kiểm quyền từng mục trong `SavedItemService.listMine` bằng batch access endpoint ở `post-service` |
| **`TD-NOTIF-01`** | `fanpage-service` / `notification-service` | PR #116 (SE214-66) | `@NguyenAnhTuM10`, `@BoyinGlasses` | Trung bình | Chấp nhận có điều kiện | Sự kiện tiếp quản Place gửi Kafka sau commit, chưa có outbox: broker lỗi lúc gửi thì thông báo bị mất (chỉ ghi log) |

---

## 2. Chi tiết từng hạng mục nợ kỹ thuật

### Nhóm A: API Gateway & Hạ tầng (`infra`)

#### 1. `TD-GW-01`: Đồng bộ cấu hình Rate Limit trong `env.example.ps1` — **Đã xử lý**
- **Phân hệ / Module:** `infra/no-docker/env.example.ps1`
- **Nguồn:** Review PR #68 (`SE214-39`) bởi `@Jandz01`.
- **Thay đổi đã thực hiện:**
  Đồng bộ về đúng default trong `infra/api-gateway/src/main/resources/application.yml`:
  ```powershell
  RATE_LIMIT_AUTH_REPLENISH = "5"
  RATE_LIMIT_AUTH_BURST = "10"
  RATE_LIMIT_WS_REPLENISH = "10"
  RATE_LIMIT_WS_BURST = "20"
  ```

#### 2. `TD-GW-02`: Bổ sung `X-Trace-Id` an toàn cho Unmatched Route 404 — **Đã xử lý**
- **Phân hệ / Module:** `infra/api-gateway`
  - Code: `com.socialapp.gateway.error.GatewayErrorWebExceptionHandler`
  - Test: `com.socialapp.gateway.error.GatewayErrorWebExceptionHandlerTest`
- **Nguồn:** Review PR #68 (`SE214-39`) bởi `@Jandz01`.
- **Thay đổi đã thực hiện:**
  Dùng chung `TraceIdResolver` để chỉ chấp nhận trace ID đúng định dạng/giới hạn độ dài từ `traceparent`, B3, custom header hoặc attribute nội bộ; nếu không hợp lệ thì sinh UUID mới. Áp dụng cho cả GlobalFilter và error handler; bổ sung test header sai định dạng, quá dài và header response không đáng tin cậy.

#### 3. `TD-GW-03`: Cập nhật số đếm test CI trong `docs/SE214-39-nghiem-thu.md` — **Đã xử lý**
- **Phân hệ / Module:** `docs/SE214-39-nghiem-thu.md`
- **Nguồn:** Review PR #68 (`SE214-39`) bởi `@Jandz01`.
- **Thay đổi đã thực hiện:**
  Cập nhật kết quả gateway sau PR #63, PR #74 và test trace ID mới: **47/47 tests PASS** trên lần chạy module sau sửa.

---

### Nhóm B: Quản lý Fanpage (`fanpage-service`)

#### 4. `TD-FP-01`: Bổ sung khóa cạnh tranh (Advisory Lock) cho nhánh Reject hồ sơ Fanpage — **Đã xử lý**
- **Phân hệ / Module:** `services/fanpage-service`
  - Code: `com.socialapp.fanpage.service.FanpageVerificationService`
  - Test: `com.socialapp.fanpage.service.FanpageVerificationServiceTest`
- **Nguồn:** Review PR #54 (`SE214-41`) bởi `@NguyenAnhTuM10`.
- **Thay đổi đã thực hiện:**
  Validate action/rejectionReason fail-fast trước, sau đó lấy PostgreSQL Transaction Advisory Lock (`pg_advisory_xact_lock`) theo `placeId` và đọc lại `currentStatus` tươi từ DB cho **cả hai nhánh** `APPROVE` và `REJECT`. Ngăn chặn race condition khi 2 Admin bấm Approve/Reject đồng thời. Bổ sung 2 unit test `reviewDecision_rejectAfterApproved_throwsConflict` và `reviewDecision_approveAfterRejected_throwsConflict`.
- **Ghi chú tích hợp:** Đã tích hợp cùng PR #69 (`SE214-60`): giữ cả kiểm tra trạng thái Place (`requireVerifiablePlace`) trong nhánh `APPROVE` lẫn advisory lock và status re-read cho cả `APPROVE` và `REJECT`.

---

### Nhóm C: Bài viết & Địa điểm (`post-service`)

#### 5. `TD-POST-01`: Tách gọi Feign client ra ngoài transaction khi tạo bài viết — **Đã xử lý**
- **Phân hệ / Module:** `services/post-service`
  - Code: `com.socialapp.post.service.PlaceLinkedPostService`
  - Test: `com.socialapp.post.service.PlaceLinkedPostTransactionBoundaryTest`
- **Nguồn:** Review PR #27 (`SE214-26`) bởi `@NguyenAnhTuM10`.
- **Thay đổi đã thực hiện:**
  Bỏ `@Transactional` khỏi `PlaceLinkedPostService.create()`. Kiểm tra replay/hash trước khi gọi Feign media để retry không phụ thuộc dịch vụ media; vẫn giữ khóa và lần kiểm tra replay thứ hai cùng validate Place/Proposal và ghi DB trong `TransactionTemplate.execute(...)`. `TransactionTemplate` bắt buộc phải dùng transaction manager thật; PostgreSQL test callers truyền transaction thật. Bổ sung kiểm tra replay khi media-service lỗi.
- **Phạm vi còn lại:** `updateReview()` và `updateShare()` vẫn gọi Feign khi đang trong `@Transactional`; theo dõi cho một đợt hardening riêng.

#### 6. `TD-POST-02`: Tối ưu truy vấn tìm kiếm Place theo tên / địa chỉ — **Hoãn (sau PR #63)**
- **Phân hệ / Module:** `services/post-service` (`PlaceReadRepository`)
- **Nguồn:** Review PR #19 và PR #58 bởi `@NguyenAnhTuM10`.
- **Lý do hoãn & hướng xử lý tiếp theo:**
  - PR #58 đã đổi truy vấn sang `strpos(translate(lower(normalize(p.name, NFC)), ...), ...) > 0`. Index `pg_trgm` đơn thuần trên `lower(name)` không được `strpos` sử dụng.
  - PR #63 đã merge `V6__review_rating_summary_version.sql`; không còn chờ giải phóng migration version. Vẫn cần đo p95 trên seed lớn trước khi chọn expression index/toán tử tìm kiếm phù hợp.

#### 7. `TD-POST-03`: Khắc phục N+1 query trong `ProposalService.pending()` — **Đã xử lý trước đó (PR #22)**
- **Phân hệ / Module:** `services/post-service` (`com.socialapp.post.proposal.ProposalService`)
- **Nguồn:** Review PR #22 (`SE214-22`) bởi `@NguyenAnhTuM10`.
- **Trạng thái thực tế:** Đã kiểm tra trên `main`: `ProposalService.details()` đã dùng batch query (`WHERE proposal_id IN (:ids)`) cho cả `place_proposal_secondary_categories` và `proposal_images`.

#### 8. `TD-POST-04`: Đảm bảo tính đơn điệu của `summaryVersion` khi xóa cứng bài viết — **Còn nợ sau PR #63**
- **Phân hệ / Module:** `services/post-service` (`PostService.deletePost`)
- **Nguồn:** Review PR #63 (`SE214-31`) bởi `@Jandz01`.
- **Trạng thái thực tế:** PR #63 đã merge và bổ sung `rating_summary_version`, nhưng `PlaceScoreRepository.summaryVersion()` vẫn tính từ các REVIEW đang tồn tại; hard-delete REVIEW làm mất đóng góp khỏi tổng và có thể khiến token giảm. Cần follow-up riêng; không còn phụ thuộc trạng thái merge của PR #63.

#### 9. `TD-POST-05`: Trả đủ các trường typed (`postType`, `version`,...) cho các API danh sách bài viết — **Để lại cho owner**
- **Phân hệ / Module:** `services/post-service` (`/api/feed/me`, `/api/posts/author/{id}`, `/api/posts/batch`)
- **Nguồn:** Review PR #60 (`SE214-27`) bởi `@Jandz01`.
- **Ghi chú:** Thuộc phạm vi hợp đồng FE/BE của đợt tích hợp danh sách bài viết (`SE214-27` / `SE214-37`).

---

### Nhóm D: Xác thực & Tài khoản (`auth-service`)

#### 10. `TD-AUTH-01`: Chuẩn hóa mã lỗi `/confirm` OTP để ngăn chặn dò tài khoản tồn tại — **Hoãn chờ duyệt contract**
- **Phân hệ / Module:** `services/auth-service`
  - Code: `com.socialapp.auth.reset.PasswordResetService`
  - Test: `com.socialapp.auth.service.PasswordResetApiTest`
- **Nguồn:** Review PR #23 (`SE214-20`) bởi `@NguyenAnhTuM10`.
- **Trạng thái:** Hoãn đổi mã lỗi. `docs/SE214-20-nghiem-thu.md` ghi baseline PM đã chốt là HTTP 429 khi hết lượt; frontend có thông báo riêng cho 429. Chỉ đổi sang 400 sau khi PO/PM duyệt contract mới và đồng bộ backend, frontend, fixture, OpenAPI/tài liệu.

#### 11. `TD-AUTH-02`: Tham số hóa test refresh token cho toàn bộ trạng thái tài khoản — **Đã xử lý**
- **Phân hệ / Module:** `services/auth-service`
  - Test: `com.socialapp.auth.service.AuthServiceTest`
- **Nguồn:** Review PR #14 bởi `@NguyenAnhTuM10`.
- **Thay đổi đã thực hiện:**
  Chuyển `refresh_bannedAccount_throwsUnauthorizedWithoutIssuingAccessToken` sang `@ParameterizedTest` với `@EnumSource(value = AccountStatus.class, mode = EnumSource.Mode.EXCLUDE, names = {"ACTIVE"})`.

---

### Nhóm E: Frontend & Mạng xã hội (`frontend-web` / `user-service`)

#### 12. `TD-FE-01`: Tối ưu hóa xử lý lỗi mạng tạm thời và loại trừ đăng xuất nhầm ở 403 — **Đã xử lý**
- **Phân hệ / Module:** `frontend-web`
  - Code: `frontend-web/src/lib/api-client.ts` (`ApiClient.refresh`)
  - Test: `frontend-web/tests/api.test.mjs`
- **Nguồn:** Review PR #14 bởi `@NguyenAnhTuM10`.
- **Thay đổi đã thực hiện:**
  Chỉ xóa phiên trong `ApiClient.refresh()` khi backend trả về HTTP `401` (`auth-service` luôn trả `401` cho token không hợp lệ/hết hạn/bị thu hồi và tài khoản non-ACTIVE), giữ nguyên phiên khi gặp HTTP `403` JSON hoặc HTML từ gateway/WAF hoặc lỗi `5xx`/mạng tạm thời. Bổ sung exponential backoff theo phiên (`1s`, `2s`, `4s`… tối đa `30s`, reset khi refresh thành công hoặc `setSession`) kèm unit test cho `403`, `401`, chuỗi backoff và reset phiên.

#### 13. `TD-FE-02`: Tự động hủy quan hệ Follow hai chiều khi Block ở Backend — **Để lại cho owner**
- **Phân hệ / Module:** `services/user-service` (`FriendshipService.block()`)
- **Nguồn:** Thảo luận PR #64 (`SE214-38`) giữa `@NguyenAnhTuM10` và `@BoyinGlasses`.
- **Ghi chú:** Cần ticket BE riêng cho `user-service` để xóa Follow 2 chiều nguyên tử khi chặn.

---

### Nhóm F: Tương tác & Lưu bài viết (`reaction-service`)

#### 14. `TD-REACTION-01`: Thay kiểm quyền từng mục trong `SavedItemService.listMine` bằng batch access endpoint — **Hoãn (chờ batch access RPC)**
- **Phân hệ / Module:** `services/reaction-service` (`SavedItemService.listMine`) và `services/post-service` (endpoint batch access nội bộ mới)
- **Nguồn:** Review PR #122 (`SE214-76`) bởi `@NguyenAnhTuM10`.
- **Hiện trạng & giới hạn đã ghi nhận (`shortcut:`):**
  - `SavedItemService.listMine` hiện kiểm quyền từng mục bằng RPC tuần tự và chặn trên số bản ghi thô được quét (`maxRawScan = Math.min(1000, Math.max(200, targetNeeded * 4))`) để tránh N+1 không giới hạn khi chưa chạm vào `post-service`.
  - Hai hệ quả đi kèm của giới hạn này: (1) `Page.totalElements` trả về chỉ là **cận dưới** (tối đa `offset + pageSize + 1` trong phạm vi `maxRawScan`) đủ để báo `hasNext()`, không phải tổng số mục hợp lệ toàn bảng; (2) nếu toàn bộ 200 bản ghi thô mới nhất ở trang đầu đều bị ẩn/xóa/thu hồi quyền, trang đầu có thể trả rỗng dù phía sau còn mục hợp lệ.
- **Hướng xử lý tiếp theo:** Bổ sung endpoint kiểm quyền theo lô (batch access) ở `post-service` (hoặc dọn bản ghi saved mồ côi) trong một đợt follow-up riêng khi danh sách lưu lớn hoặc có số liệu đo độ trễ thực tế.

### Nhóm G: Thông báo (`fanpage-service` / `notification-service`)

#### 15. `TD-NOTIF-01`: Bảo đảm gửi sự kiện tiếp quản Place bằng outbox — **Chấp nhận có điều kiện**
- **Phân hệ / Module:** `services/fanpage-service` (`FanpageVerificationService.sendTakeover`), topic `fanpage-place-verified-events`, `services/notification-service` (`FanpageTakeoverListener`).
- **Nguồn:** Review PR #116 (`SE214-66`) bởi `@NguyenAnhTuM10` và `@BoyinGlasses`.
- **Hiện trạng & giới hạn đã ghi nhận (`shortcut:`):**
  - Sự kiện được gửi trong `afterCommit` sau khi hồ sơ xác minh chuyển `APPROVED`, nên không bao giờ phát sự kiện cho một lần duyệt bị rollback.
  - Nếu Kafka lỗi đúng lúc gửi (lỗi ném ra ngay hoặc lỗi broker/metadata trả về qua `CompletableFuture`), lần duyệt vẫn trả `APPROVED`, lỗi được ghi `log.error` kèm `verificationId`/`placeId`, nhưng **không có cơ chế gửi lại**: các tác giả REVIEW của Place đó không nhận thông báo tiếp quản.
  - Phía nhận đã chống trùng theo `fanpage-takeover:{verificationId}:{authorId}`, nên gửi lại cùng sự kiện là an toàn.
- **Lý do chấp nhận:** Thông báo tiếp quản là thông tin, không ảnh hưởng quyền sở hữu Place hay dữ liệu REVIEW; trạng thái tiếp quản vẫn đúng trên Place dù thông báo bị mất.
- **Hướng xử lý tiếp theo:** Ghi sự kiện vào bảng outbox trong cùng transaction duyệt, có job gửi lại định kỳ (đánh dấu đã gửi khi Kafka xác nhận). Khóa chống trùng phía `notification-service` giữ nguyên nên không cần đổi listener.
