# SE214-55 / GitHub #96 — Quy trình gắn tag v1.0 và ghi chú phát hành

- Jira: [SE214-55](https://edison001002019.atlassian.net/browse/SE214-55) · Issue: [#96](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/96)
- Người phụ trách phát hành (issue #96 — TV2 Tech Lead / Scrum Master): Tú (`@NguyenAnhTuM10`). Người soạn tài liệu: Tiến Sơn (`@Jandz01`). Đồng xác nhận phát hành (PO): Trường Sơn (`@robinson1712`).
- Reviewer PR: Tú (`@NguyenAnhTuM10`, chính); Thiên Sơn (`@BoyinGlasses`, phụ).
- Phụ thuộc: kiểm thử hồi quy [#90](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/90), production Azure [#93](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/93).
- Ghi chú phát hành (bản nháp): [RELEASE_NOTES_v1.0.md](RELEASE_NOTES_v1.0.md).

## Trạng thái ngày 29/11/2026 (baseline `main` `33a7e7f`): chưa đủ điều kiện gắn tag

Tag `v1.0` **chưa được tạo**. Repo chưa có tag nào. Các điều kiện ở mục 1 chưa đạt:

| Điều kiện | Trạng thái |
|---|---|
| Hồi quy tích hợp toàn hệ thống #90 | Mở (PR #138 khóa ma trận 50 AT + 9 TC; CI Actions 48/50 AT PASS, cục bộ `33a7e7f` đã xác minh 15/15 module Maven + `G4ChatStompLiveAcceptanceTest` 3/3 PASS + 445/445 unit & 16/16 Chrome E2E PASS; E2E live trên hạ tầng thật vẫn `BLOCKED`) |
| Production Azure #93 | Mở (PR #137 đã mở; VM Azure chưa bật & chưa smoke live) |
| Review bảo mật JWT & hợp nhất G4 #88 | Mở |
| Lỗi P0 backend về riêng tư/toàn vẹn dữ liệu #91 | Mở |
| Lỗi P0 giao diện #92 (gồm gỡ gate UI `/proposals`) | Mở (PR #108, #123 đã merge `TD-FE-01`; gỡ cờ preview `/proposals` đang mở tại **PR #140**) |
| Hạn mức GitHub Actions tổ chức | Đang chạm giới hạn (`steps = 0` từ `27/11/2026`; cần mở lại để xác nhận CI xanh trên commit ứng viên) |
| Xác nhận PO và TL | Chưa có |

Tài liệu này chốt trước cách gắn tag, nội dung release notes và phương án rollback để khi đủ điều kiện chỉ cần điền số liệu và thực hiện.

## 1. Điều kiện bắt buộc trước khi gắn tag

1. Commit ứng viên nằm trên `main`, đã qua PR có review, và run CI `Build and test` + `Test and build native Next.js UI` của chính commit đó **PASS**.
2. #90 có ma trận hồi quy chạy trên commit ứng viên (hoặc commit chỉ khác bằng tài liệu), không còn ca P0 Fail.
3. Không còn issue P0 mở về bảo mật hoặc toàn vẹn dữ liệu (#91 và các bug mới phát sinh từ #90).
4. Commit ứng viên đã deploy lên production/staging (#93), gỡ cờ build-time `NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW` cho `/proposals` và `/proposals/admin` (thuộc #92/#93) để luồng đề xuất/duyệt chạy được trên UI Cloudflare Workers (hoặc chốt rõ kiểm tra luồng #4 qua API và ghi nhận vào mục Hạn chế), và smoke lại sau deploy đạt (mục 4).
5. PO và TL ký xác nhận ở mục 6.

Thiếu một điều kiện thì **không** gắn tag. Nếu buổi nghiệm thu đến trước khi đủ điều kiện, trình bày release notes ở trạng thái nháp và nói rõ điều kiện nào còn thiếu.

## 2. Gắn tag

Chỉ người được TL chỉ định thực hiện, sau khi đã hoàn tất deploy, smoke (mục 4), điền đủ số liệu thực tế vào bản ghi chú phát hành (gỡ nhãn `BẢN NHÁP` và toàn bộ placeholder `⟨…⟩`, hợp nhất commit cập nhật `docs/RELEASE_NOTES_v1.0.md` lên `main` hoặc lưu bản cuối đã được PO/TL duyệt), và có xác nhận ở mục 6:

```powershell
git fetch origin --tags

# 1. Xác nhận bản ghi chú phát hành không còn placeholder '⟨' hoặc nhãn 'BẢN NHÁP'
$notesFile = "docs/RELEASE_NOTES_v1.0.md"  # bản đã điền số liệu trên main hoặc đường dẫn file cuối đã duyệt
if (Select-String -Path $notesFile -Pattern '⟨|BẢN NHÁP' -Encoding utf8 -Quiet) {
    throw "Release notes vẫn còn placeholder hoặc nhãn BẢN NHÁP — dừng phát hành."
}

# 2. Gắn annotated tag trực tiếp lên đúng SHA đã deploy (không dùng git switch --detach)
git tag -a v1.0 <SHA-ứng-viên> -m "SE214 v1.0 — xem docs/RELEASE_NOTES_v1.0.md"
git push origin v1.0

# 3. Tạo GitHub Release từ bản ghi chú đã chốt
gh release create v1.0 --verify-tag --title "SE214 v1.0" --notes-file $notesFile
```

- Gắn annotated tag trực tiếp lên `<SHA-ứng-viên>` (`git tag -a v1.0 <SHA-ứng-viên>`) mà **không** `git switch --detach <SHA-ứng-viên>`, để tag trỏ đúng commit code đã deploy/nghiệm thu trong khi `--notes-file` dùng bản `docs/RELEASE_NOTES_v1.0.md` đã điền đầy đủ số liệu (commit SHA, run CI, biên bản xác minh VM, bảng smoke, xác nhận PO/TL).
- Không gắn tag lên HEAD của `main` nếu HEAD đã khác `<SHA-ứng-viên>`.
- Không xóa hay gắn lại `v1.0` sau khi đã push. Nếu cần sửa, phát hành `v1.0.1`.
- Workflow hiện có không chạy theo tag, nên việc gắn tag không tự deploy.

## 3. Liên kết tag với môi trường, kiểm thử và artifact

Điền vào release notes trước khi tạo GitHub Release:

| Mục | Nguồn |
|---|---|
| Commit SHA | SHA được tag |
| Run CI | Run `ci-cd.yml` trên SHA đó |
| Artifact publish backend (CI) | Artifact `backend-release-evidence-<SHA>` của workflow `Publish backend release` (`release-gate.json` và `release-evidence.json` — lưu ý file của CI luôn mang `deployment_status: "PENDING_VM_VERIFICATION"`, `health: "NOT_OBSERVED"`, chỉ xác nhận đã publish Blob + `latest.json`) |
| Biên bản xác minh VM sau deploy | File `.runtime/verified-release-evidence.json` do operator tạo bằng `infra/azure/release_evidence.py` từ `/var/lib/doan-deploy/state.json` và health nội bộ trên VM theo [SE214-28-CD.md](SE214-28-CD.md) (yêu cầu `deployment_status: "PASS"`, `health: "UP"`, `active_revision == <SHA>`) |
| Frontend | Deployment Cloudflare Workers của SHA đó (ghi rõ Worker version/deployment ID) |
| Môi trường | URL production/staging từ #93 |
| Tài liệu test | Ma trận hồi quy #90 và các biên bản `docs/SE214-*-nghiem-thu.md` liên quan |

## 4. Kiểm tra lại sau deploy

Trên môi trường đã deploy SHA ứng viên, với tài khoản seed (xem `docs/SE214-53-kich-ban-demo.md` mục 4):

| # | Luồng | Kết quả |
|---|---|---|
| 1 | Health check nội bộ trên VM qua kênh quản trị private (không gọi qua Caddy/Gateway vì Caddy chỉ proxy `/api/*`, `/ws*`, `/ws-notifications*` và `/actuator/*` trả 404 từ ngoài): gọi `http://127.0.0.1:<port>/actuator/health` (HTTP 200, `status=UP`) cho mọi service trong `/opt/doan/releases/<active_revision>/deployment.json`; đối chiếu `/var/lib/doan-deploy/state.json` (`status: "healthy"`, `revision == active_revision == <SHA>`); chạy `python infra/azure/release_evidence.py --gate ... --deployment-url ... --run-url ... --status ... --health ... --output .runtime/verified-release-evidence.json` trả `deployment_status: "PASS"`, `health: "UP"` | ⟨Pass/Fail⟩ |
| 2 | Đăng nhập / đăng xuất | ⟨Pass/Fail⟩ |
| 3 | Tìm Place, mở trang Place có bản đồ | ⟨Pass/Fail⟩ |
| 4 | Đề xuất Place → Admin duyệt → bài chờ được đăng *(yêu cầu đã gỡ cờ `NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW` cho `/proposals` và `/proposals/admin` thuộc #92/#93; nếu UI proposals chưa mở trên production thì kiểm tra luồng tương đương qua API và ghi rõ vào mục Hạn chế)* | ⟨Pass/Fail⟩ |
| 5 | Đăng SHARE và REVIEW, chấm điểm cộng đồng | ⟨Pass/Fail⟩ |
| 6 | REVIEW Bạn bè: bạn bè thấy đủ, người ngoài thấy ẩn danh, bị Block không thấy | ⟨Pass/Fail⟩ |
| 7 | Ảnh bài Bạn bè: người ngoài mở URL nhận 404 | ⟨Pass/Fail⟩ |

Chi tiết lệnh thu thập `vm-status.json`, `vm-health.json` và tạo `.runtime/verified-release-evidence.json` xem tại mục "Xác minh sau deploy" trong [SE214-28-CD.md](SE214-28-CD.md). Ghi người kiểm tra, thời điểm và ảnh chụp/log vào release notes.

## 5. Rollback

**Backend (Azure VM)** — theo mục "Rollback native" trong [SE214-28-CD.md](SE214-28-CD.md):

1. TL quyết định rollback; tạm dừng merge vào `main` để publisher không đổi pointer.
2. Operator được ủy quyền đưa `latest.json` về revision trước (`previous_revision` từ `state.json`, kèm checksum/digest tương ứng); không ghi đè package, không sửa state thủ công.
3. Thu thập lại state, health nội bộ của tất cả service; chạy verifier (`infra/azure/release_evidence.py`) với `release-gate.json` của revision cũ và lưu receipt riêng.
4. Ghi rollback target, thời gian, nguyên nhân vào biên bản TL và vào GitHub Release (mục "Sự cố").

**Frontend (Cloudflare Workers):**

- Khi lỗi nằm ở frontend hoặc lệch hợp đồng sau khi backend rollback, chuyển vào thư mục `frontend-web` (`cd frontend-web`) với đầy đủ biến môi trường `CLOUDFLARE_ACCOUNT_ID` và `CLOUDFLARE_API_TOKEN` (như job production trong `.github/workflows/ci-cd.yml`), sau đó chạy `npx wrangler rollback <version-id> --config wrangler.production.jsonc` (hoặc redeploy commit/revision trước đã kiểm chứng bằng `npm run cloudflare:deploy:production`), kiểm tra lại URL production và ghi version ID trước/sau vào biên bản sự cố.

**Cơ sở dữ liệu và migration:**

- Các migration Flyway hiện có tại `services/auth-service/src/main/resources/db/migration/` (`V1`–`V3`) và `services/post-service/src/main/resources/db/migration/` (`V1`–`V7`, gồm `V6_1__seed_place_attributes.sql` và `V7__fanpage_review_replies.sql`) không xóa hay đổi tên bảng/cột, nên runtime bản trước vẫn chạy được trên schema mới. Trước khi gắn tag `v1.0` thực tế, TL/DevOps kiểm tra lại toàn bộ migration mới bổ sung trong Flyway (`services/*/src/main/resources/db/migration/`) và mọi script migration phát sinh dưới `infra/azure/` (nếu có); nếu có thay đổi phá vỡ tương thích ngược, phải chốt phương án xử lý dữ liệu trước khi phát hành.
- Với lần deploy production đầu tiên, rollback target có thể chưa tồn tại (`null`): khi đó phương án là dừng dịch vụ và giữ nguyên dữ liệu, ghi rõ trong release notes.

## 6. Xác nhận phát hành

| Vai trò | Người | Xác nhận | Thời điểm |
|---|---|---|---|
| PO | Trường Sơn (`@robinson1712`) | ⟨☐⟩ | ⟨…⟩ |
| Tech Lead | Tú (`@NguyenAnhTuM10`) | ⟨☐⟩ | ⟨…⟩ |

Xác nhận được ghi bằng comment trên issue #96 kèm SHA, để có dấu vết.
