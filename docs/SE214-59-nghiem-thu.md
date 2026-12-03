# SE214-59 / GitHub #102 — Dashboard quản trị nâng cao (Nghiệm thu P1)

## 1. Phạm vi và căn cứ

- **GitHub Issue:** [#102 — [SE214-59] Dashboard quản trị nâng cao](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/102)
- **Jira:** [SE214-59](https://edison001002019.atlassian.net/browse/SE214-59) (`P1`, Sprint 3 — ngoài cổng nghiệm thu cốt lõi MVP P0)
- **SRS:** §2.2 Dashboard quản trị nâng cao (kiểm duyệt báo cáo, nhật ký quản trị `admin_audit_logs`, khóa/mở tài khoản, liên kết nhanh hàng chờ MVP)
- **Baseline & nhánh hoàn thiện:** PR `#141` đã merge tại `8b0ee98` trên `main`; hoàn thiện kiểm chứng & bổ sung tại nhánh `feature/102-se214-59-completion`

## 2. Ma trận đối chiếu Acceptance Criteria (`AC1`–`AC3`)

| AC | Yêu cầu nghiệm thu | Cài đặt Backend / Frontend | Bằng chứng kiểm thử | Trạng thái |
|---|---|---|---|---|
| **AC1** | Admin hệ thống xem được `/admin` và gọi được API quản trị; User thường và chủ/quản lý Fanpage (`USER`) bị chặn ở cả UI lẫn API (`403 PERMISSION_DENIED`), thống nhất `ADMIN` và `ROLE_ADMIN` | - `CurrentUserContext.hasAdminRole()` & `hasAdminRole(roles)` (`common/common-lib`)<br>- `ModerationService`, `AccountAdminService`, `ProposalService`, `ProposalDecisionService`, `PlaceQueryService`, `FanpageVerificationService`<br>- `system-admin-access.ts`, `admin-dashboard-nav.tsx` (`AdminDashboardNavItem`), `admin-dashboard.tsx` | - `CurrentUserContextTest` (1/1)<br>- `ModerationServiceTest` (29/29, gồm `getReport_nonAdmin_throwsForbidden`, `listReports_roleAdmin_succeeds`)<br>- `ModerationControllerTest` (5/5, gồm `403 PERMISSION_DENIED` và clamp `size <= 100`)<br>- `AccountAdminServiceTest` (12/12, gồm `ban_byRoleAdminPrefix_succeeds`)<br>- `ProposalApiTest` (17/17), `PlaceQueryServiceTest` (`ROLE_ADMIN`), `ProposalDecisionPostgresTest` (`ROLE_ADMIN`)<br>- `FanpageVerificationServiceTest` (35/35)<br>- `admin-dashboard-nav.test.mjs` (2/2)<br>- Chrome E2E `test_connected_admin_dashboard` (trên `backend-fixture.mjs`): `son@example.test` & `friend@example.test` bị chặn `/admin` (`role="alert"`, `0` API admin call, `403`) | **Đạt** |
| **AC2** | Số liệu KPI, phân bố, nhật ký và xử lý vi phạm khớp dữ liệu gốc; có nguồn/công thức minh bạch, phân trang danh sách (`30`/`50`), cảnh báo cửa sổ mẫu biểu đồ (`<= 100`), không lộ PII hay nội dung `FRIENDS` | - `admin-dashboard-contract.ts` (`ADMIN_METRIC_SOURCES`, `buildChartWindowInfo`, `canGoToPreviousPage`, `canGoToNextPage`, `resolveClampedPage`, strip extra fields)<br>- `admin-dashboard.tsx` (`DistributionCard` badge `*-truncated`, `AdminPaginationBar`, tự lùi trang khi trang cuối rỗng, `size=30` Reports, `size=50` Audit Logs)<br>- `ModerationController.listReports` giới hạn `size` `1..100`<br>- `i18n.ts` (VI/EN) | - `admin-dashboard-contract.test.mjs` (7/7)<br>- `admin-dashboard-ui.test.mjs` (9/9: chặn non-admin, truncation badge, phân trang `Prev`/`Next`, reset `page=0` khi đổi bộ lọc, tự lùi trang khi trang cuối rỗng)<br>- `admin-dashboard-fixture.test.mjs` (1/1: 403/409, lọc `audit-logs`, ban/unban)<br>- `ModerationAuditPostgresTest.dashboardMetricsReconcileWithRawPostgresRowsAndContainNoPiiOrFriendsContent` (Postgres thật trên CI)<br>- Chrome E2E `test_connected_admin_dashboard` (**chạy trên fixture `frontend-web/tests/backend-fixture.mjs`, chưa chứng minh E2E đa service trên backend thật**): kiểm KPI (`4`), che dấu `FRIENDS_SECRET_BODY_DO_NOT_LEAK`/`/api/media/`/`@example.test`, phân trang `35` report | **Đạt** (native PG test chạy trên CI; E2E chạy qua fixture) |
| **AC3** | Không ảnh hưởng luồng duyệt MVP (`/proposals/admin`, `/pages/verifications/admin`) và có danh sách hạng mục P1 trình PO phê duyệt | - `fetchAdminQueueOverview()` dùng `Promise.allSettled` chỉ đọc số lượng (`size=100` proposals, `size=1` verifications)<br>- Quick links sang `/proposals/admin` & `/pages/verifications/admin`<br>- Banner `admin-p1-scope-badge` + bảng ký duyệt dưới đây | - Chrome E2E `test_connected_admin_dashboard` + `test_connected_fanpage` (2/2 PASS) kiểm tra `/admin`, `/proposals/admin`, `/pages/verifications/admin` trên 1440×900 & 375×812 (Light/Dark, VI/EN)<br>- Bảng Scope Sign-Off mục 5 | **PENDING PO APPROVAL** (chờ PO chốt bật P1) |

## 3. Định nghĩa nguồn số liệu & Công thức đối soát (`ADMIN_METRIC_SOURCES`)

| Thẻ KPI / Biểu đồ | Endpoint nguồn | Bảng PostgreSQL gốc | Công thức đối soát & ghi chú giới hạn cửa sổ |
|---|---|---|---|
| **Báo cáo chờ xử lý (`pendingReports`)** | `GET /api/moderation/reports?status=PENDING&size=1` | `sma_moderation.reports` (`status = 'PENDING'`) | `data.totalElements` = `SELECT count(*) FROM reports WHERE status = 'PENDING'` |
| **Tổng báo cáo (`totalReports`)** | `GET /api/moderation/reports?page=0&size=100` | `sma_moderation.reports` | `data.totalElements` = `SELECT count(*) FROM reports`. Ba biểu đồ phân bố (`chart-reports-status`, `chart-reports-target`, `chart-reports-reason`) tổng hợp trên cửa sổ tải về tối đa `100` bản ghi mới nhất; khi `totalElements > content.length`, mỗi card hiển thị badge `*-truncated` (`Hiển thị {loaded}/{total} bản ghi mới nhất`) |
| **Nhật ký quản trị (`auditLogs`)** | `GET /api/moderation/audit-logs?page=0&size=100` | `sma_moderation.admin_audit_logs` | `data.totalElements` = `SELECT count(*) FROM admin_audit_logs`. Biểu đồ `chart-audit-outcomes` đếm `SUCCESS`, `DENIED`, `FAILED` trên cửa sổ tải về tối đa `100` bản ghi mới nhất và hiển thị badge `*-truncated` khi bị cắt cửa sổ |
| **Hàng chờ duyệt MVP (`pendingQueues`)** | `GET /api/place-proposals?status=PENDING&size=100` + `GET /api/fanpage-verifications?status=PENDING&size=1` | `sma_post.place_proposals`, `sma_fanpage.fanpage_place_verifications` | `proposals.length + verifications.totalElements` qua `Promise.allSettled`; nếu `proposals.length >= 100` hiển thị hậu tố `+` |
| **Danh sách thao tác** | Tab Báo cáo (`size=30`) & Tab Nhật ký (`size=50`) | `reports`, `admin_audit_logs` | Phân trang qua `reports-pagination` (`Prev`/`Next`) và `audit-pagination` (`Prev`/`Next`); đổi bộ lọc tự đặt lại `page = 0` |

## 4. Bằng chứng không can thiệp hàng chờ MVP P0

- Các trang `/proposals/admin` (`ProposalController`, `ProposalDecisionController` / `ProposalService`, `ProposalDecisionService`) và `/pages/verifications/admin` (`FanpageVerificationController` / `FanpageVerificationService`) giữ nguyên luồng nghiệp vụ và quyền truy cập độc lập.
- Việc thống nhất `CurrentUserContext.hasAdminRole()` giữ nguyên từ chối `USER`/`FANPAGE` và đồng bộ cả `ModerationService`, `AccountAdminService`, `ProposalService`, `ProposalDecisionService` và `PlaceQueryService` cùng nhận `ADMIN` và `ROLE_ADMIN` như `FanpageVerificationService` và frontend.
- `AdminDashboardContent` đọc số lượng hai hàng chờ MVP qua `Promise.allSettled` (chỉ `GET`, không mutate) nên lỗi ở một queue không làm sập `/admin` và không ảnh hưởng hàng chờ MVP.

## 5. Bảng phê duyệt phạm vi P1 (`PENDING PO APPROVAL`)

| Nhóm tính năng trên `/admin` | Thành phần cụ thể | Quyền & Ràng buộc dữ liệu | Trạng thái phê duyệt PO (`@robinson1712`) |
|---|---|---|---|
| **4 KPI Cards** | Báo cáo chờ xử lý, Tổng báo cáo, Tổng nhật ký quản trị, Hàng chờ duyệt MVP | Chỉ `ADMIN` / `ROLE_ADMIN`; hiển thị nguồn + công thức | **PENDING PO APPROVAL** |
| **4 Biểu đồ phân bố** | Trạng thái báo cáo, Loại đối tượng, Lý do báo cáo, Kết quả nhật ký | Tổng hợp trên cửa sổ `<= 100` bản ghi mới nhất; có badge `*-truncated` khi bị cắt | **PENDING PO APPROVAL** |
| **Tab Báo cáo vi phạm** | Lọc `status`/`targetType`, phân trang `30`/trang, xem chi tiết, `DISMISS` / `REMOVE_CONTENT` | Cấm `REMOVE_CONTENT` với loại cũ `REEL`/`STORY`/`GROUP`; không hiển thị nội dung `FRIENDS` hoặc media/email/phone | **PENDING PO APPROVAL** |
| **Tab Nhật ký quản trị** | Lọc `actorId`/`targetType`/`targetId`/`action`, phân trang `50`/trang | Chỉ đọc log `SUCCESS`/`DENIED`/`FAILED` của `moderation-service` & `auth-service` | **PENDING PO APPROVAL** |
| **Tab Khóa / Mở tài khoản** | `Ban` / `Unban` theo Account ID + lý do bắt buộc (`<= 500` ký tự) | Chặn tự khóa (`CANNOT_BAN_SELF`), thu hồi refresh token & JWT qua gateway, ghi audit | **PENDING PO APPROVAL** |
| **Liên kết nhanh MVP** | Nút mở `/proposals/admin` và `/pages/verifications/admin` | Chuyển trang sang queue MVP hiện có, không chỉnh sửa queue MVP | **PENDING PO APPROVAL** |

## 6. Kết quả chạy kiểm thử thực tế (sau chỉnh sửa cuối cùng)

Môi trường local: Windows 11, JDK 26 (truyền `-Dlombok.version=1.18.42 -DargLine="-Dnet.bytebuddy.experimental=true"` không sửa `pom.xml`), Node `v24.14.0` / `v26.8.1`, Chrome headless CDP.

- **Backend Maven (`mvn -B -pl common/common-lib,services/moderation-service,services/auth-service,services/post-service,services/fanpage-service -am test ...`):** Exit `0` (`BUILD SUCCESS`, tổng `633` test: `488` PASS, `0` FAIL, `0` ERROR, `145` SKIPPED):
  - `common-lib`: `18/18` PASS (`CurrentUserContextTest`: `1/1`, `0` skipped)
  - `auth-service`: `88` run, `68` PASS, `20` skipped (native PG tests khi `RUN_NATIVE_POSTGRES_TESTS` chưa bật; `AccountAdminServiceTest`: `12/12`, `AdminAccountControllerTest`: `4/4`)
  - `post-service`: `388` run, `270` PASS, `118` skipped (`ProposalApiTest`: `17/17`)
  - `fanpage-service`: `97` run, `93` PASS, `4` skipped (`FanpageVerificationServiceTest`: `35/35`)
  - `moderation-service`: `42` run, `39` PASS, `3` skipped (`ModerationControllerTest`: `4/4`, `AdminAuditServiceTest`: `6/6`, `ModerationServiceTest`: `29/29`, `ModerationAuditPostgresTest`: biên dịch sạch, skipped `3` do `RUN_NATIVE_POSTGRES_TESTS` chưa bật)
  - *Ghi chú PostgreSQL local:* Khi thử bật `RUN_NATIVE_POSTGRES_TESTS=true` với `postgresql-x64-18` cục bộ mặc định `DB_PASSWORD=socialapp-ci`, Postgres cục bộ từ chối xác thực (`FATAL: password authentication failed for user "postgres"`); do đó `ModerationAuditPostgresTest` được kiểm tra biên dịch đầy đủ cục bộ và chạy đối chứng dữ liệu Postgres thật trên CI GitHub Actions (`RUN_NATIVE_POSTGRES_TESTS=true`).
- **Frontend Next.js (`frontend-web`):**
  - `node --test infra/no-docker/nextjs/run.test.mjs`: `1/1` PASS
  - `eslint src`: exit `0` (`0` lỗi)
  - `tsc --noEmit`: exit `0` (`0` lỗi)
  - `node --experimental-strip-types --test tests/*.test.mjs`: `545/545` PASS (gồm `admin-dashboard-contract.test.mjs`: `7/7`, `admin-dashboard-api.test.mjs`: `4/4`, `admin-dashboard-ui.test.mjs`: `8/8`, `admin-dashboard-nav.test.mjs`: `2/2`, `admin-dashboard-fixture.test.mjs`: `1/1`, `i18n.test.mjs`: `10/10`)
  - `GATEWAY_UPSTREAM=http://127.0.0.1:3399 NEXT_PUBLIC_WS_BASE_URL=http://127.0.0.1:3399 npm --prefix frontend-web run build`: exit `0` (build production Next.js `16.4.3` thành công cả route `/admin`)
  - Chrome Connected E2E (`NEXT_PORT=3302 FIXTURE_PORT=3399 python frontend-web/tests/run_connected.py test_connected_admin_dashboard test_connected_fanpage`): `2/2` groups PASS (`test_connected_runner`: `15/15` ok)
- **PR & Commit Hygiene:**
  - `python .github/scripts/test_validate_pr.py -v`: `5/5` ok
  - `python .github/scripts/test_merge_pr.py -v`: `6/6` ok
