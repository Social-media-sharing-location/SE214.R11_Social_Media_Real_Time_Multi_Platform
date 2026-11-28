# SE214-52 / GitHub #93 — Triển khai môi trường production trên Microsoft Azure

## 1. Thông tin chung & Trạng thái cổng phát hành

| Mục | Giá trị |
| --- | --- |
| **Jira / GitHub Issue** | [SE214-52](https://edison001002019.atlassian.net/browse/SE214-52) · Issue `#93` *(giữ **OPEN** qua `Refs #93` cho tới khi hoàn tất `#88`, `#90`, bật VM Azure và chạy smoke thực tế)* |
| **Cổng / Sprint** | Cổng **G5** · Sprint 3 |
| **Chủ sở hữu & Thực hiện chuẩn bị** | Minh (`@BlueSilhouette26` — DevOps) · Tiến Sơn (`@Jandz01` hỗ trợ chuẩn bị runbook & script smoke) |
| **Reviewer** | Chính: Tú (`@NguyenAnhTuM10`, Tech Lead) · Phụ: Thiên Sơn (`@BoyinGlasses`) |
| **Baseline mã nguồn đối chiếu** | `origin/main` `33a7e7f` (đã gồm G2 `#36/#37`, G3 `#132`, G4 backend `#130/#131/#133`, CD gate `SE214-28`) |
| **Trạng thái triển khai thực tế** | **`HOLD_BLOCKED — CHUẨN BỊ SẴN SÀNG, CHƯA BẬT DEPLOY PRODUCTION`** |

> **Xác nhận trung thực phạm vi PR này:** PR chuẩn bị hoàn chỉnh tài liệu vận hành deploy/smoke/restore/rollback và script kiểm chứng production không rò rỉ bí mật (`infra/azure/smoke_production.py` + `infra/azure/tests/test_smoke_production.py`). **Chưa** khởi động VM Azure, **chưa** bật cờ `STAGING_DEPLOY_ENABLED` / `AZURE_BACKEND_DEPLOY_ENABLED`, và **chưa** ký nghiệm thu production vì còn phụ thuộc `#88` (`SE214-48`), `#90` (`SE214-49`) đang mở và cần xác nhận của Tech Lead (`@NguyenAnhTuM10`) trước khi phát hành.

---

## 2. Kiến trúc & Tài nguyên Production đã chốt (AC1)

Đối chiếu `infra/azure/DEPLOYMENT.md`, `infra/azure/SE214_REPO_MIGRATION.md`, `docs/SE214-28-CD.md` và `docs/SE214-28-nghiem-thu.md`:

| Thành phần | Tài nguyên / Cấu hình chuẩn | Nguyên tắc bảo mật |
| --- | --- | --- |
| **Azure Subscription & RG** | Azure for Students (Spending limit: On) · Resource Group `doan1-demo-rg` | Giữ VM ở trạng thái `deallocated` ngoài khung giờ kiểm thử/demo để tiết kiệm credit (`manage-vm.ps1`) |
| **Backend VM** | `doan1-backend` · Ubuntu 24.04 x64 (Trusted Launch) · `Standard_E2as_v4` (2 vCPU / 16 GB RAM, Central India) · IP `20.219.159.34` | NSG chỉ mở TCP `80/443` cho Caddy và SSH giới hạn IP quản trị; 19 Java JAR, Kafka, Eureka, Config Server, Valkey chỉ nghe trên `127.0.0.1` |
| **Backend Origin & Proxy** | `https://doan1-165c7def.centralindia.cloudapp.azure.com` (Caddy TLS tự động) | Caddy chỉ proxy `/api/**`, `/ws/**`, `/ws-notifications/**`; mặc định trả `404` cho `/actuator/**`, `/internal/**`, `/docs/**` |
| **Cơ sở dữ liệu & Cache** | Supabase PostgreSQL (10 schema, Flyway `V1`–`V7`), MongoDB Atlas (4 DB, allowlist IP VM), native Valkey/Redis loopback có mật khẩu (`configure_native_redis.py`) | Không lộ connection string/password trong Git; mật khẩu cấp riêng qua `BACKEND_ENV_PS1` |
| **Lưu trữ Media (S3 Private)** | Supabase Storage S3-compatible · `STORAGE_PRIVATE_BUCKET` bắt buộc cho `POST` media (`SE214-28`, `SE214-62`) | Ảnh/video bài `FRIENDS` đi qua `/api/media/{id}/content/{filename}` với kiểm tra quyền từng request (`Cache-Control: private, no-store`) |
| **Frontend Production** | Next.js trên Cloudflare Workers (`doan1-next.24521533.workers.dev`) · `frontend-web/wrangler.production.jsonc` | `API_BASE_URL`, `GATEWAY_UPSTREAM`, `NEXT_PUBLIC_WS_BASE_URL` đều trỏ `https://<AZURE_BACKEND_HOST>` (không localhost, không credential) |
| **Google Maps API Key (NFR-13)** | Biến build/runtime Next.js dành riêng cho domain production | Giới hạn HTTP referrer chỉ gồm `https://doan1-next.24521533.workers.dev/*` (và domain custom nếu có); bật đúng Maps JavaScript API; đặt cảnh báo quota/billing |

### Checklist Secrets, Variables & OIDC (tuyệt đối không lưu trong repo)

- **GitHub Environment Secrets (`staging` / `production` theo duyệt TL):**
  - `BACKEND_ENV_PS1`: toàn bộ `$CloudEnvironment` (DB, MongoDB, JWT secret, S3 private bucket, SMTP OTP, Redis password) — **không** lưu trùng ở repository secret sau khi đã chuyển vào environment.
  - `CLOUDFLARE_API_TOKEN`: quyền deploy Cloudflare Worker `doan1-next`.
- **GitHub Repository / Environment Variables:**
  - `CLOUDFLARE_ACCOUNT_ID`, `AZURE_BACKEND_HOST`, `AZURE_PAGES_ORIGIN`
  - `AZURE_BACKEND_CLIENT_ID`, `AZURE_TENANT_ID`, `AZURE_SUBSCRIPTION_ID`, `AZURE_RELEASE_STORAGE_ACCOUNT`
  - Cờ khóa phát hành: `AZURE_BACKEND_DEPLOY_ENABLED` và `STAGING_DEPLOY_ENABLED` giữ `false` trong giai đoạn chuẩn bị; **chỉ Tech Lead bật `true`** sau khi chốt `#88`, `#90` và kiểm tra OIDC federated credential khớp đúng subject của repo `Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform`.

---

## 3. Quy trình Deploy Production & Xác nhận Release Gate (AC1, AC3)

### Bước 1 — Xác nhận điều kiện đầu vào trước khi bật VM & deploy

1. Các phụ thuộc P0 đã đóng: `#81` (G3), `#87` (G4), `#88` (`SE214-48` Review bảo mật), `#90` (`SE214-49` Hồi quy G5), `#91` & `#92` (không còn bug P0 mở).
2. Hạn mức GitHub Actions của tổ chức `Social-media-sharing-location` đã được mở lại để workflow `CI/CD` trên `push main` đạt `completed/success` cho đúng commit/tag duyệt phát hành (`infra/azure/release_gate.py` yêu cầu `CI/CD` push `main` xanh + PR đã merged với approval không phải tác giả khớp `head.sha`).
3. Tech Lead (`@NguyenAnhTuM10`) duyệt cấu hình environment, OIDC subject và bật cờ triển khai.

### Bước 2 — Khởi động VM & chạy bản phát hành bất biến

```powershell
# 1. Kiểm tra trạng thái & khởi động VM Azure (từ máy vận hành có Azure CLI đã đăng nhập)
./infra/azure/manage-vm.ps1 -Action Status
./infra/azure/manage-vm.ps1 -Action Start
```

- Publisher workflow (`.github/workflows/backend-release.yml`) chạy sau `CI/CD` xanh trên `main`, kiểm tra `infra/azure/release_gate.py`, đóng gói native JAR qua `infra/azure/package_backend.py`, kiểm bất biến gói bằng `infra/azure/release_package_check.py` (`--overwrite false`), upload `packages/<SHA>.tar.gz` vào private Blob container `releases`, cập nhật `latest.json` và xuất artifact `backend-release-evidence-<SHA>` (trạng thái ban đầu: `PENDING_VM_VERIFICATION`).
- Trên VM, systemd timer `doan-auto-update` (cài từ `infra/azure/install-auto-update.sh`) gọi `infra/azure/deploy_agent.py` tải đúng revision từ `latest.json`, khởi động tuần tự tầng lõi (Kafka → Eureka → Config Server → Auth → User → Gateway) rồi các service nghiệp vụ.

### Bước 3 — Thu thập Health Check nội bộ & xác nhận `release_evidence.py` (AC2)

Qua kênh quản trị private (SSH từ IP được phép trong NSG, không mở cổng nội bộ ra Internet):

1. Đọc `/var/lib/doan-deploy/state.json`, chỉ trích lọc các trường allowlist (`revision`, `active_revision`, `previous_revision`, `status`, `deployed_at`) lưu thành `.runtime/vm-status.json`.
2. Kiểm tra `http://127.0.0.1:<port>/actuator/health` cho **toàn bộ 19 service** liệt kê trong `/opt/doan/releases/<active_revision>/deployment.json`; chỉ ghi `{"status":"UP"}` vào `.runtime/vm-health.json` khi 19/19 trả HTTP `200` và `UP`.
3. Xác nhận receipt (đảm bảo `active_revision == expected SHA`, `status == healthy`, `health == UP`):

```powershell
python infra/azure/release_evidence.py `
  --gate .runtime/release-gate.json `
  --deployment-url https://doan1-165c7def.centralindia.cloudapp.azure.com `
  --run-url https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/actions/runs/<PUBLISHER_RUN_ID> `
  --status .runtime/vm-status.json `
  --health .runtime/vm-health.json `
  --output .runtime/verified-release-evidence.json
```

---

## 4. Quy trình Smoke Test Production Auth → Place → Post → Review (AC2)

Sử dụng công cụ `infra/azure/smoke_production.py` mới bổ sung (chỉ dùng thư viện chuẩn Python, nhận tài khoản qua biến môi trường, tự động khử toàn bộ token/mật khẩu khỏi báo cáo JSON):

```powershell
# Khai báo tài khoản kiểm thử trong phiên shell hiện tại (không lưu vào Git)
$env:SMOKE_EMAIL = "<tai-khoan-kiem-thu>"
$env:SMOKE_PASSWORD = "<mat-khau-kiem-thu>"

# Chế độ an toàn chỉ đọc + kiểm ranh giới bảo mật Gateway (/actuator, /internal, forged header)
python infra/azure/smoke_production.py `
  --base-url https://doan1-165c7def.centralindia.cloudapp.azure.com `
  --commit-sha <DEPLOYED_40_CHAR_SHA> `
  --output .runtime/smoke-readonly-receipt.json

# Chế độ ghi đầy đủ Auth -> Place -> Post (SHARE) -> REVIEW kèm tự động dọn bài smoke
python infra/azure/smoke_production.py `
  --base-url https://doan1-165c7def.centralindia.cloudapp.azure.com `
  --commit-sha <DEPLOYED_40_CHAR_SHA> `
  --place-id <ACTIVE_PLACE_ID> `
  --write-smoke `
  --output .runtime/smoke-write-receipt.json
```

**Các kiểm tra bắt buộc của `smoke_production.py`:**
1. `gateway_blocks_public_actuator`: `GET /actuator/health` qua Caddy công khai phải trả `401`/`403`/`404` (tuyệt đối không trả `200`).
2. `gateway_blocks_internal_routes`: `GET /internal/**` qua proxy công khai phải trả `401`/`403`/`404`.
3. `gateway_rejects_unauthenticated_forged_identity`: `GET /api/users/me` mang header giả `X-User-Id: forged-admin`, `X-User-Roles: ADMIN` (không JWT) phải trả `401`.
4. `auth_login` & `auth_session_me`: đăng nhập `POST /api/auth/login` nhận `accessToken` trong RAM và gọi `GET /api/users/me` đạt `200`.
5. `place_list_guest_read`, `place_detail_read`, `place_rating_read`, `place_attributes_read`, `place_posts_read`: xác nhận luồng đọc Place công khai/đăng nhập đạt `200`.
6. Khi bật `--write-smoke`: tạo `SHARE` (`POST /api/posts` kèm `Idempotency-Key`), đọc lại `GET /api/posts/{id}`, dọn sạch bằng `DELETE /api/posts/{id}`, và kiểm chứng tạo + dọn `REVIEW` (`authorScore: 4`).
7. Kiểm tra log trên VM (`journalctl -u doan-* --since "15 min ago"`) không chứa chuỗi JWT/mật khẩu thô (NFR-06) và kiểm tra trình duyệt thật trên `https://doan1-next.24521533.workers.dev` (có Google Maps API key thật để chốt nốt 5 bước smoke live G2 / `#34`).

---

## 5. Quy trình Rollback & Restore (AC3)

### 5.1. Rollback tự động & thủ công cho ứng dụng

1. **Rollback tự động trong `deploy_agent.py`:** nếu bản mới không vượt qua kiểm tra health toàn bộ service lõi sau khi promote, agent tự phục hồi systemd units + cấu hình Caddy về `previous_revision` và đánh dấu `failed_revision`.
2. **Rollback thủ công có kiểm soát (chỉ thực hiện khi Tech Lead phê duyệt):**
   - Tạm khóa merge/publisher (`AZURE_BACKEND_DEPLOY_ENABLED=false`, `STAGING_DEPLOY_ENABLED=false`) để tránh CI ghi đè `latest.json` trong lúc rollback.
   - Đọc `previous_revision` từ `/var/lib/doan-deploy/state.json` đã xác minh; kiểm tra gói immutable `packages/<previous_revision>.tar.gz` còn tồn tại trên private Blob và lấy đúng `sha256` + `backend_digest` từ gói cũ.
   - Lưu bản sao dự phòng của `latest.json` hiện tại vào vùng private, rồi cập nhật `latest.json` trỏ về `previous_revision` (không sửa tay symlink hay giả trạng thái).
   - Chờ timer hoặc kích hoạt `sudo systemctl start doan-auto-update.service`, thu lại `vm-status.json` & `vm-health.json`, xác nhận bằng `release_evidence.py` theo `release-gate.json` của bản cũ, và chạy lại `smoke_production.py`.
3. **Rollback Frontend (Cloudflare Workers):** dùng `npx wrangler rollback` trong `frontend-web/` (hoặc redeploy từ commit/tag ổn định trước đó trên Cloudflare Dashboard).

### 5.2. Giới hạn Restore cơ sở dữ liệu (Bắt buộc lưu ý)

- **Đổi pointer `latest.json` chỉ rollback mã chạy (JAR/config), KHÔNG tự đảo ngược migration Flyway (`V1`–`V7`) hay thay đổi dữ liệu đã ghi.**
- Trước mọi đợt nâng cấp có thay đổi schema/dữ liệu trên production, operator phải chụp snapshot/backup trước cutover cho:
  - Supabase PostgreSQL (`pg_dump` / Point-in-Time Recovery snapshot),
  - MongoDB Atlas (On-Demand Cloud Backup Snapshot cho `chat-service` & `notification-service`),
  - Manifest media S3 private (`media_files` & bucket private theo `docs/SE214-28-nghiem-thu.md`).
- Nếu sự cố liên quan hỏng dữ liệu/migration không tương thích ngược: giữ ứng dụng ở chế độ bảo trì, thực hiện restore DB từ snapshot trước cutover rồi mới rollback ứng dụng về bản tương ứng.

---

## 6. Bằng chứng kiểm tra cục bộ & Các hạng mục còn mở trước phát hành

- **Kiểm tra tự động cục bộ cho script mới (`infra/azure/tests/test_smoke_production.py`):**
  - Chạy `python -m unittest infra/azure/tests/test_smoke_production.py -v` — kiểm chứng 6/6 ca (read-only smoke + khử bí mật, write smoke + cleanup, phát hiện lộ `/actuator/health`, từ chối URL HTTP công khai, xử lý đăng nhập lỗi 401 không lộ mật khẩu, khử bí mật lồng nhau) đều **PASS**.
  - Bộ `infra/azure/tests` nền (`test_auto_deploy.py`, `test_native_redis.py`, `test_release_evidence.py`, `test_release_gate.py`, `test_release_package_check.py`, `test_reliable_startup.py`) tiếp tục **PASS** (34/34 test không phụ thuộc `pwsh` trên Windows; 2 test `test_release_environment.py` chạy `pwsh` trên Ubuntu CI).
- **Trạng thái các hạng mục chặn đóng `#93` (`SE214-52`):**
  1. `#88` (`SE214-48` — Review bảo mật JWT, phân quyền và hợp nhất nhánh G4): **OPEN / BLOCKED**.
  2. `#90` (`SE214-49` — Kiểm thử hồi quy tích hợp toàn hệ thống G5): **OPEN / BLOCKED**.
  3. Hạn mức GitHub Actions của tổ chức `Social-media-sharing-location`: đang chạm giới hạn `Billing & plans`, cần mở lại để chạy `CI/CD` xanh trên `main` cho `release_gate.py`.
  4. Triển khai sống trên VM Azure (`doan1-backend`) + thu `verified-release-evidence.json` + chạy `smoke_production.py` trên URL thật + **xác nhận ký duyệt của Tech Lead (`@NguyenAnhTuM10`)**: **PENDING**.

| Vai trò | Người phụ trách | Trạng thái phê duyệt trước phát hành |
| --- | --- | --- |
| **DevOps triển khai** | Minh (`@BlueSilhouette26`) / Tiến Sơn (`@Jandz01` chuẩn bị runbook & script) | Đã chuẩn bị runbook + script smoke (`Refs #93`) |
| **Tech Lead** | Tú (`@NguyenAnhTuM10`) | **PENDING — Chờ rà soát `#88`, `#90` và bật cờ deploy** |
| **Product Owner** | Trường Sơn (`@robinson1712`) | **PENDING — Chờ xác nhận bản phát hành sau smoke sống** |
