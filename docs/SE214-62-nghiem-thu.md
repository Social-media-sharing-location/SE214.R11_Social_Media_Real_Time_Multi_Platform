# SE214-62 / GitHub #46 — Bảo vệ ảnh và video của bài Bạn bè khi truy cập bằng URL

## Phạm vi và căn cứ

- Issue: https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/46
- Jira: https://edison001002019.atlassian.net/browse/SE214-62 · liên quan SE214-28, SE214-37
- SRS v1.4: FR-09, NFR-01, NFR-02, T-04, AT-30. Kiến trúc: `docs/sprint-0/PB-01_Kien_truc_D06.md` (DTO ẩn danh riêng, URL theo quyền, không cache dùng chung).
- Nhánh: `fix/46-friends-media-url-access`. Reviewer chính: Tú.

SE214-28 đã đưa media Post mới vào bucket private và đọc bytes qua `/api/media/{id}/content/...` có kiểm quyền. Ticket này xử lý các phần còn hở: dữ liệu hệ thống trong URL/metadata làm lộ người đăng, phản hồi phân biệt "không tồn tại" với "không có quyền", và media Post cũ vẫn nằm ở bucket public (mục "Chốt chuyển đổi dữ liệu cũ" của `SE214-28-nghiem-thu.md`).

## Thay đổi

**media-service**

- URL media Post mới là `/api/media/{id}/content/media.<ext>`; đuôi lấy theo content type. Object key private là `POST/{id}`. URL và key không còn chứa user ID hay tên file gốc (tên file gốc có thể là tên người, số giấy tờ…).
- `GET /api/media/{id}`: người xem được phép nhưng không phải người đăng nhận metadata với `ownerId = null`. Người đăng và caller nội bộ (Feign, không có viewer) giữ nguyên dữ liệu. Phản hồi có `Cache-Control: private, no-store` và `Vary: Authorization`.
- Không tồn tại, không phải media private, và không có quyền đều trả cùng một lỗi 404 `Media not found`, không kèm ID. URL lấy từ phiên khác không dùng để dò được media có tồn tại hay không.
- Bytes: thêm `Referrer-Policy: no-referrer`; giữ `Content-Disposition: inline` không có tên file.
- `LegacyPostMediaMigration`: chuyển media Post cũ sang bucket private. Mặc định tắt (`MEDIA_LEGACY_MIGRATION_MODE=OFF`); `DRY_RUN` chỉ liệt kê ID và kích thước; `APPLY` chuyển. Chạy trước `PrivateBucketInitializer`, nên initializer vẫn chặn khởi động nếu còn sót file.

**post-service**

- `POST /internal/posts/media-references?from=&to=` (không có route ở gateway): đổi URL public cũ thành URL API trong `post_media_urls`. Chỉ nhận `from` là URL tuyệt đối cũ và `to` đúng mẫu `/api/media/{id}/content/media[.ext]`, nên không dùng được để gắn media vào bài khác hoặc đưa media về dạng public.
- Quyền đọc media giữ nguyên quy tắc `canView` của bài: REVIEW Bạn bè chỉ bạn bè (không có Block) và người đăng đọc được. Người ngoài đọc REVIEW ẩn danh tại Place không nhận được media, kể cả khi có URL.

## Quy trình chuyển dữ liệu cũ (operator, cần TL duyệt)

1. Sao lưu `media_files` (schema media) và `post_media_urls` (schema post).
2. Cấu hình `STORAGE_PRIVATE_BUCKET`, đặt `MEDIA_LEGACY_MIGRATION_MODE=DRY_RUN`, khởi động một instance media-service và đọc log danh sách (chỉ ID và kích thước, không ghi URL/key cũ vì có user ID).
3. Đặt `APPLY` và khởi động một instance duy nhất, post-service phải đang chạy. Với từng file: copy sang `POST/{id}` ở bucket private → so SHA-256 bản copy → đổi tham chiếu trong Post → xóa object public cũ → cập nhật `media_files`. Nếu một bước lỗi, file đó giữ nguyên trạng thái cũ và service dừng với lỗi; sửa nguyên nhân rồi chạy lại. Key/URL chỉ phụ thuộc media ID nên chạy lại không tạo bản trùng.
4. Đặt lại `OFF`. Purge CDN cho các URL cũ nếu có CDN phía trước storage.

## Đối chiếu AC

| AC | Kết quả local | Bằng chứng |
|---|---|---|
| URL trực tiếp áp dụng quyền của bài, không cấp thêm quyền | Đạt | `PrivateMediaTest` (bạn bè đọc được rồi mất quyền khi bài đổi quyền, người lạ/ẩn danh/URL dùng lại bị 404, fail-closed khi post-service lỗi); `PostServiceTest.friendsReviewMediaAtPlaceIsReadableOnlyByFriendsWithoutBlock`; `LegacyPostMediaMigrationMinioTest`: URL public cũ trả 403/404 sau khi chuyển, bản private không đọc ẩn danh được |
| API, dữ liệu trả về và cache cùng quyền; media không lộ danh tính | Đạt | `MediaServiceTest.upload_postMediaKeyAndUrlCarryNeitherUploaderNorOriginalFilename`; `PrivateMediaTest.friendSeesMediaMetadataWithoutUploaderIdWhileOwnerKeepsIt` (kèm header no-store/Vary), `bytesResponseNamesNoFileAndSendsNoReferrer`; frontend đã dùng Blob trong RAM, `cache: "no-store"`, hủy khi đổi phiên |
| Kiểm thử tài khoản có/không có quyền, URL từ phiên khác | Đạt | `PrivateMediaTest.reusedUrlFromAnotherSessionGetsTheSameAnswerAsMissingMedia`; `PostMigrationPostgresTest.legacyMediaRewritePointsEveryPostAtTheProtectedUrl` (PostgreSQL thật); `LegacyPostMediaMigrationTest` (9 ca: tắt, dry-run, thứ tự bước, copy lỗi, post-service lỗi, chạy lại, thiếu object, sai kích thước, cấu hình sai) |

## Kết quả chạy

- Backend (trừ auth-service, không đổi), PostgreSQL 16 thật cho các test `*PostgresTest`: 648 test, 0 lỗi; 4 test bỏ qua do thiếu biến môi trường riêng.
- `LegacyPostMediaMigrationMinioTest` với MinIO thật (`MEDIA_TEST_MINIO_URL`, `MEDIA_TEST_MINIO_ACCESS_KEY`, `MEDIA_TEST_MINIO_SECRET_KEY`): đạt.
- Frontend `node --test tests/*.test.mjs`: 177/177. Frontend không cần sửa vì regex đường dẫn media đã nhận `media.<ext>`.

## Còn lại ngoài ticket

- Chạy chuyển dữ liệu trên staging/production cần TL duyệt và backup như trên.
- File media Post cũ đã upload giữ nguyên metadata nhúng trong file (EXIF…); ticket này không sửa nội dung file.
- Video vẫn tải nguyên file tối đa 50 MB qua Blob như SE214-28; chưa hỗ trợ HTTP Range.
- Admin duyệt Proposal xem ảnh Proposal qua metadata vẫn theo hành vi hiện có, không thuộc ticket này.
