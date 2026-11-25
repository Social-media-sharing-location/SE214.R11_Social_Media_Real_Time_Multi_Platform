# SE214-55 / GitHub #96 — Quy trình gắn tag v1.0 và ghi chú phát hành

- Jira: [SE214-55](https://edison001002019.atlassian.net/browse/SE214-55) · Issue: [#96](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/96)
- Người phụ trách: Trường Sơn (`@robinson1712`). Reviewer chính: Tú (`@NguyenAnhTuM10`); phụ: Thiên Sơn (`@BoyinGlasses`), Tiến Sơn (`@Jandz01`).
- Phụ thuộc: kiểm thử hồi quy [#90](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/90), production Azure [#93](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/93).
- Ghi chú phát hành (bản nháp): [RELEASE_NOTES_v1.0.md](RELEASE_NOTES_v1.0.md).

## Trạng thái ngày 26/11/2026: chưa đủ điều kiện gắn tag

Tag `v1.0` **chưa được tạo**. Repo chưa có tag nào. Các điều kiện ở mục 1 chưa đạt:

| Điều kiện | Trạng thái |
|---|---|
| Hồi quy tích hợp toàn hệ thống #90 | Mở |
| Production Azure #93 | Mở |
| Lỗi P0 backend về riêng tư/toàn vẹn dữ liệu #91 | Mở |
| Lỗi P0 giao diện #92 | Mở |
| Xác nhận PO và TL | Chưa có |

Tài liệu này chốt trước cách gắn tag, nội dung release notes và phương án rollback để khi đủ điều kiện chỉ cần điền số liệu và thực hiện.

## 1. Điều kiện bắt buộc trước khi gắn tag

1. Commit ứng viên nằm trên `main`, đã qua PR có review, và run CI `Build and test` + `Test and build native Next.js UI` của chính commit đó **PASS**.
2. #90 có ma trận hồi quy chạy trên commit ứng viên (hoặc commit chỉ khác bằng tài liệu), không còn ca P0 Fail.
3. Không còn issue P0 mở về bảo mật hoặc toàn vẹn dữ liệu (#91 và các bug mới phát sinh từ #90).
4. Commit ứng viên đã deploy lên production/staging (#93) và smoke lại sau deploy đạt (mục 4).
5. PO và TL ký xác nhận ở mục 6.

Thiếu một điều kiện thì **không** gắn tag. Nếu buổi nghiệm thu đến trước khi đủ điều kiện, trình bày release notes ở trạng thái nháp và nói rõ điều kiện nào còn thiếu.

## 2. Gắn tag

Chỉ người được TL chỉ định thực hiện, sau khi có xác nhận ở mục 6:

```powershell
git fetch origin --tags
git switch --detach <SHA-ứng-viên>
git tag -a v1.0 -m "SE214 v1.0 — xem docs/RELEASE_NOTES_v1.0.md"
git push origin v1.0
gh release create v1.0 --verify-tag --title "SE214 v1.0" --notes-file docs/RELEASE_NOTES_v1.0.md
```

- Dùng annotated tag, gắn đúng SHA đã deploy và đã được ký xác nhận; không gắn lên HEAD của `main` nếu HEAD đã khác SHA đó.
- Không xóa hay gắn lại `v1.0` sau khi đã push. Nếu cần sửa, phát hành `v1.0.1`.
- Workflow hiện có không chạy theo tag, nên việc gắn tag không tự deploy.

## 3. Liên kết tag với môi trường, kiểm thử và artifact

Điền vào release notes trước khi tạo GitHub Release:

| Mục | Nguồn |
|---|---|
| Commit SHA | SHA được tag |
| Run CI | Run `ci-cd.yml` trên SHA đó |
| Artifact backend | Artifact `backend-release-evidence-<SHA>` của workflow `Publish backend release` (`release-gate.json`, `release-evidence.json`) |
| Frontend | Deployment Cloudflare Workers của SHA đó |
| Môi trường | URL production/staging từ #93 |
| Tài liệu test | Ma trận hồi quy #90 và các biên bản `docs/SE214-*-nghiem-thu.md` liên quan |

## 4. Kiểm tra lại sau deploy

Trên môi trường đã deploy SHA ứng viên, với tài khoản seed (xem `docs/SE214-53-kich-ban-demo.md` mục 4):

| # | Luồng | Kết quả |
|---|---|---|
| 1 | Health check tất cả service qua Gateway; `release-evidence.json` báo `healthy` đúng SHA | ⟨Pass/Fail⟩ |
| 2 | Đăng nhập / đăng xuất | ⟨Pass/Fail⟩ |
| 3 | Tìm Place, mở trang Place có bản đồ | ⟨Pass/Fail⟩ |
| 4 | Đề xuất Place → Admin duyệt → bài chờ được đăng | ⟨Pass/Fail⟩ |
| 5 | Đăng SHARE và REVIEW, chấm điểm cộng đồng | ⟨Pass/Fail⟩ |
| 6 | REVIEW Bạn bè: bạn bè thấy đủ, người ngoài thấy ẩn danh, bị Block không thấy | ⟨Pass/Fail⟩ |
| 7 | Ảnh bài Bạn bè: người ngoài mở URL nhận 404 | ⟨Pass/Fail⟩ |

Ghi người kiểm tra, thời điểm và ảnh chụp/log vào release notes.

## 5. Rollback

Theo mục "Rollback native" trong [SE214-28-CD.md](SE214-28-CD.md):

1. TL quyết định rollback; tạm dừng merge vào `main` để publisher không đổi pointer.
2. Operator được ủy quyền đưa `latest.json` về revision trước (checksum/digest tương ứng); không ghi đè package, không sửa state thủ công.
3. Thu thập lại state, health của tất cả service; chạy verifier với `release-gate.json` của revision cũ và lưu receipt riêng.
4. Ghi rollback target, thời gian, nguyên nhân vào biên bản TL và vào GitHub Release (mục "Sự cố").

Migration Flyway hiện có không xóa hay đổi tên bảng/cột, nên runtime bản trước vẫn chạy được trên schema mới. Với lần deploy production đầu tiên, rollback target có thể chưa tồn tại: khi đó phương án là dừng dịch vụ và giữ nguyên dữ liệu, ghi rõ trong release notes.

## 6. Xác nhận phát hành

| Vai trò | Người | Xác nhận | Thời điểm |
|---|---|---|---|
| PO | Trường Sơn (`@robinson1712`) | ⟨☐⟩ | ⟨…⟩ |
| Tech Lead | Tú (`@NguyenAnhTuM10`) | ⟨☐⟩ | ⟨…⟩ |

Xác nhận được ghi bằng comment trên issue #96 kèm SHA, để có dấu vết.
