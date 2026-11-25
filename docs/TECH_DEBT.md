# Kế hoạch và Danh mục nợ kỹ thuật (Technical Debt Backlog)

Tài liệu này tổng hợp toàn bộ các hạng mục nợ kỹ thuật, các điểm tối ưu hóa hiệu năng, và các góp ý non-blocking từ các đợt code review của toàn bộ các Pull Request (từ PR #14 đến PR #68).

---

## 1. Bảng tổng hợp nợ kỹ thuật (Overview Matrix)

| Mã ID | Phân hệ / Module | Nguồn / PR gốc | Reviewer | Mức độ | Trạng thái | Tóm tắt hạng mục |
| :--- | :--- | :--- | :--- | :---: | :--- | :--- |
| **`TD-GW-01`** | `infra/no-docker` | PR #68 (SE214-39) | `@Jandz01` | Thấp | **Đã xử lý** | Đồng bộ hạn mức Rate Limit trong `env.example.ps1` khớp với `application.yml` |
| **`TD-GW-02`** | `infra/api-gateway` | PR #68 (SE214-39) | `@Jandz01` | Thấp | **Đã xử lý** | Bổ sung fallback gán `X-Trace-Id` cho phản hồi 404 Unmatched Route |
| **`TD-GW-03`** | `docs` | PR #68 (SE214-39) | `@Jandz01` | Thấp | **Đã xử lý** | Cập nhật số đếm test thực tế (40/40) trong `docs/SE214-39-nghiem-thu.md` |
| **`TD-FP-01`** | `fanpage-service` | PR #54 (SE214-41) | `@NguyenAnhTuM10` | Trung bình | **Đã xử lý** | Bổ sung khóa cạnh tranh (Advisory Lock) cho nhánh Reject hồ sơ Fanpage |
| **`TD-POST-01`** | `services/post-service` | PR #27 (SE214-26) | `@NguyenAnhTuM10` | Trung bình | **Đã xử lý** | Tách gọi Feign client (`accounts`, `media`) ra ngoài transaction khi tạo bài |
| **`TD-POST-02`** | `services/post-service` | PR #19, #58 | `@NguyenAnhTuM10` | Thấp | Hoãn (sau PR #63) | Đo p95 trên seed lớn và thiết kế index khớp query folded của `PlaceReadRepository` |
| **`TD-POST-03`** | `services/post-service` | PR #22 (SE214-22) | `@NguyenAnhTuM10` | Thấp | **Đã xử lý trước đó** | `ProposalService.details()` đã dùng batch query `WHERE proposal_id IN (:ids)` từ PR #22 |
| **`TD-POST-04`** | `services/post-service` | PR #63 (SE214-31) | `@Jandz01` | Thấp | Chờ PR #63 merge | Đảm bảo tính đơn điệu của `summaryVersion` khi xóa cứng bài viết |
| **`TD-POST-05`** | `services/post-service` | PR #60 (SE214-27) | `@Jandz01` | Thấp | Để lại cho owner | Trả đủ các trường typed (`postType`, `version`, `placeId`,...) trong API danh sách bài |
| **`TD-AUTH-01`** | `services/auth-service` | PR #23 (SE214-20) | `@NguyenAnhTuM10` | Thấp | **Đã xử lý** | Chuẩn hóa mã lỗi `/confirm` OTP về HTTP 400 để ngăn chặn dò tài khoản tồn tại |
| **`TD-AUTH-02`** | `services/auth-service` | PR #14 | `@NguyenAnhTuM10` | Thấp | **Đã xử lý** | Tham số hóa unit test refresh token cho toàn bộ trạng thái tài khoản non-ACTIVE |
| **`TD-FE-01`** | `frontend-web` | PR #14 | `@NguyenAnhTuM10` | Thấp | Để lại cho owner | Không tự đăng xuất khi gặp 403 tạm thời và bổ sung exponential backoff khi refresh |
| **`TD-FE-02`** | `services/user-service` | PR #64 (SE214-38) | `@NguyenAnhTuM10` | Thấp | Để lại cho owner | Bổ sung tự động hủy quan hệ Follow hai chiều khi thực hiện Block ở Backend |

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

#### 2. `TD-GW-02`: Bổ sung `X-Trace-Id` cho Unmatched Route 404 — **Đã xử lý**
- **Phân hệ / Module:** `infra/api-gateway`
  - Code: `com.socialapp.gateway.error.GatewayErrorWebExceptionHandler`
  - Test: `com.socialapp.gateway.error.GatewayErrorWebExceptionHandlerTest`
- **Nguồn:** Review PR #68 (`SE214-39`) bởi `@Jandz01`.
- **Thay đổi đã thực hiện:**
  Bổ sung `resolveTraceId(ServerWebExchange)` đọc fallback theo thứ tự `GATEWAY_TRACE_ID` → `traceparent` → `X-B3-TraceId` → `X-Trace-Id` → sinh `UUID` mới và luôn gắn vào header `X-Trace-Id` của response lỗi (gồm cả 404 unmatched route không đi qua `GlobalFilter`). Bổ sung 4 unit test kiểm chứng.

#### 3. `TD-GW-03`: Cập nhật số đếm test CI trong `docs/SE214-39-nghiem-thu.md` — **Đã xử lý**
- **Phân hệ / Module:** `docs/SE214-39-nghiem-thu.md`
- **Nguồn:** Review PR #68 (`SE214-39`) bởi `@Jandz01`.
- **Thay đổi đã thực hiện:**
  Cập nhật bảng kết quả kiểm thử `infra/api-gateway` từ `32/32` lên **`40/40 tests PASS`** (bao gồm 36 tests tại thời điểm PR #68 và 4 tests mới từ `TD-GW-02`).

---

### Nhóm B: Quản lý Fanpage (`fanpage-service`)

#### 4. `TD-FP-01`: Bổ sung khóa cạnh tranh (Advisory Lock) cho nhánh Reject hồ sơ Fanpage — **Đã xử lý**
- **Phân hệ / Module:** `services/fanpage-service`
  - Code: `com.socialapp.fanpage.service.FanpageVerificationService`
  - Test: `com.socialapp.fanpage.service.FanpageVerificationServiceTest`
- **Nguồn:** Review PR #54 (`SE214-41`) bởi `@NguyenAnhTuM10`.
- **Thay đổi đã thực hiện:**
  Validate action/rejectionReason fail-fast trước, sau đó lấy PostgreSQL Transaction Advisory Lock (`pg_advisory_xact_lock`) theo `placeId` và đọc lại `currentStatus` tươi từ DB cho **cả hai nhánh** `APPROVE` và `REJECT`. Ngăn chặn race condition khi 2 Admin bấm Approve/Reject đồng thời. Bổ sung 2 unit test `reviewDecision_rejectAfterApproved_throwsConflict` và `reviewDecision_approveAfterRejected_throwsConflict`.

---

### Nhóm C: Bài viết & Địa điểm (`post-service`)

#### 5. `TD-POST-01`: Tách gọi Feign client ra ngoài transaction khi tạo bài viết — **Đã xử lý**
- **Phân hệ / Module:** `services/post-service`
  - Code: `com.socialapp.post.service.PlaceLinkedPostService`
  - Test: `com.socialapp.post.service.PlaceLinkedPostTransactionBoundaryTest`
- **Nguồn:** Review PR #27 (`SE214-26`) bởi `@NguyenAnhTuM10`.
- **Thay đổi đã thực hiện:**
  Bỏ `@Transactional` khỏi `PlaceLinkedPostService.create()`. Tách các lời gọi Feign (`accounts.get`, `media.get`) và kiểm tra profanity thực hiện **trước** khi mở transaction; chỉ phần khóa idempotency/review, kiểm tra Place/Proposal và ghi DB mới chạy trong `TransactionTemplate.execute(...)`. Bổ sung `PlaceLinkedPostTransactionBoundaryTest` chứng minh thứ tự thực thi và không mở DB transaction khi Feign thất bại.

#### 6. `TD-POST-02`: Tối ưu truy vấn tìm kiếm Place theo tên / địa chỉ — **Hoãn (sau PR #63)**
- **Phân hệ / Module:** `services/post-service` (`PlaceReadRepository`)
- **Nguồn:** Review PR #19 và PR #58 bởi `@NguyenAnhTuM10`.
- **Lý do hoãn & hướng xử lý tiếp theo:**
  - PR #58 đã đổi truy vấn sang `strpos(translate(lower(normalize(p.name, NFC)), ...), ...) > 0`. Index `pg_trgm` đơn thuần trên `lower(name)` không được `strpos` sử dụng, đồng thời `V6` hiện đang được dùng bởi PR #63 (`V6__review_rating_summary_version.sql`).
  - Cần đợi PR #63 merge, đo p95 thực tế trên tập dữ liệu seed lớn, sau đó bật `pg_trgm` ở mức DB (`public`/`extensions`) kết hợp expression index trên chuỗi đã fold và chuyển toán tử tìm kiếm sang `LIKE` có escape.

#### 7. `TD-POST-03`: Khắc phục N+1 query trong `ProposalService.pending()` — **Đã xử lý trước đó (PR #22)**
- **Phân hệ / Module:** `services/post-service` (`com.socialapp.post.proposal.ProposalService`)
- **Nguồn:** Review PR #22 (`SE214-22`) bởi `@NguyenAnhTuM10`.
- **Trạng thái thực tế:** Đã kiểm tra trên `main`: `ProposalService.details()` đã dùng batch query (`WHERE proposal_id IN (:ids)`) cho cả `place_proposal_secondary_categories` và `proposal_images`.

#### 8. `TD-POST-04`: Đảm bảo tính đơn điệu của `summaryVersion` khi xóa cứng bài viết — **Chờ PR #63 merge**
- **Phân hệ / Module:** `services/post-service` (`PostService.deletePost`)
- **Nguồn:** Review PR #63 (`SE214-31`) bởi `@Jandz01`.
- **Trạng thái thực tế:** PR #63 hiện vẫn đang `OPEN` nên `summaryVersion` chưa có trên `main`. Sẽ xử lý cùng đợt tích hợp `SE214-31` / `SE214-37`.

#### 9. `TD-POST-05`: Trả đủ các trường typed (`postType`, `version`,...) cho các API danh sách bài viết — **Để lại cho owner**
- **Phân hệ / Module:** `services/post-service` (`/api/feed/me`, `/api/posts/author/{id}`, `/api/posts/batch`)
- **Nguồn:** Review PR #60 (`SE214-27`) bởi `@Jandz01`.
- **Ghi chú:** Thuộc phạm vi hợp đồng FE/BE của đợt tích hợp danh sách bài viết (`SE214-27` / `SE214-37`).

---

### Nhóm D: Xác thực & Tài khoản (`auth-service`)

#### 10. `TD-AUTH-01`: Chuẩn hóa mã lỗi `/confirm` OTP để ngăn chặn dò tài khoản tồn tại — **Đã xử lý**
- **Phân hệ / Module:** `services/auth-service`
  - Code: `com.socialapp.auth.reset.PasswordResetService`
  - Test: `com.socialapp.auth.service.PasswordResetApiTest`
- **Nguồn:** Review PR #23 (`SE214-20`) bởi `@NguyenAnhTuM10`.
- **Thay đổi đã thực hiện:**
  Chuyển `PasswordResetService.limited()` trả `HttpStatus.BAD_REQUEST` (400) thay vì `HttpStatus.TOO_MANY_REQUESTS` (429), dùng chung message `"OTP không hợp lệ, đã hết hạn hoặc đã dùng"` với trường hợp `invalid()` để phản hồi không phân biệt email có tồn tại/đã sai 5 lần hay không. Đã đối chiếu `frontend-web/src/components/password-reset-dialog.tsx`: UI hiển thị `cause.message` an toàn khi không phải 429.

#### 11. `TD-AUTH-02`: Tham số hóa test refresh token cho toàn bộ trạng thái tài khoản — **Đã xử lý**
- **Phân hệ / Module:** `services/auth-service`
  - Test: `com.socialapp.auth.service.AuthServiceTest`
- **Nguồn:** Review PR #14 bởi `@NguyenAnhTuM10`.
- **Thay đổi đã thực hiện:**
  Chuyển `refresh_bannedAccount_throwsUnauthorizedWithoutIssuingAccessToken` sang `@ParameterizedTest` với `@EnumSource(value = AccountStatus.class, mode = EnumSource.Mode.EXCLUDE, names = {"ACTIVE"})`.

---

### Nhóm E: Frontend & Mạng xã hội (`frontend-web` / `user-service`)

#### 12. `TD-FE-01`: Tối ưu hóa xử lý lỗi mạng tạm thời và loại trừ đăng xuất nhầm ở 403 — **Để lại cho owner**
- **Phân hệ / Module:** `frontend-web`
- **Nguồn:** Review PR #14 bởi `@NguyenAnhTuM10`.
- **Ghi chú:** Cần đánh giá đồng bộ cơ chế refresh token và chính sách HTTP 403 từ gateway/WAF phía Frontend.

#### 13. `TD-FE-02`: Tự động hủy quan hệ Follow hai chiều khi Block ở Backend — **Để lại cho owner**
- **Phân hệ / Module:** `services/user-service` (`FriendshipService.block()`)
- **Nguồn:** Thảo luận PR #64 (`SE214-38`) giữa `@NguyenAnhTuM10` và `@BoyinGlasses`.
- **Ghi chú:** Cần ticket BE riêng cho `user-service` để xóa Follow 2 chiều nguyên tử khi chặn.
