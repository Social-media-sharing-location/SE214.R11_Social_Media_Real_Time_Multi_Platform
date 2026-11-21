# SE214-28 — S3 private và CD staging

## Trạng thái và phạm vi đã thống nhất

User xác nhận chuẩn bị PR trên hạ tầng Azure hiện có; TL review trước khi đổi cloud hoặc deploy. PR không tạo VM, bucket hay environment, không bật flag CD, không thay secrets và không migrate dữ liệu thật. Bằng chứng hiện tại là code/test/CI; **nghiệm thu Azure staging thực tế còn chờ cấu hình và TL cho phép**.

## Media mới và quyền đọc

- MediaPurpose POST lưu ở bucket riêng qua S3 SDK hoặc MinIO hiện có; STORAGE_PRIVATE_BUCKET/CLOUD_STORAGE_PRIVATE_BUCKET là cấu hình bắt buộc cho upload Post. Không fallback sang bucket public nếu thiếu cấu hình.
- API upload trả `/api/media/{id}/content/{filename}`, không trả URL object storage hay presigned URL. GET bytes kiểm danh tính và quyền Post hiện tại; owner có thể preview trước khi đăng, người khác phải có ít nhất một Post của đúng owner chứa media và được phép xem. Public Post giả của người khác không cấp quyền cho ảnh gốc.
- Gateway vẫn xác thực JWT. Browser gửi Bearer bằng fetch, nhận Blob URL trong RAM, không nhét token vào URL. Response bytes dùng private/no-store và Vary Authorization. Blob bị hủy khi đóng preview, logout hoặc đổi phiên; video dùng giới hạn upload hiện có 50MB, chưa triển khai streaming dung lượng lớn.
- Nếu Post service không xác minh được quyền, backend từ chối đọc; dùng lại cùng URL bằng tài khoản không có quyền không nhận được bytes. Preview/MediaGrid/PostCard đều dùng cơ chế mới.

Metadata phục vụ Feign nội bộ không có viewer vẫn hoạt động trên mạng loopback tin cậy (để giữ tương thích SE214-22). Gateway chặn mọi yêu cầu media không JWT và gán danh tính cho caller ngoài; caller ngoài có JWT vẫn chịu ACL metadata. Ngoại lệ nội bộ chỉ trả metadata, không trả bytes/object key/presigned URL. Không mở trực tiếp cổng media-service ra Internet.

## Chốt chuyển đổi dữ liệu cũ — phối hợp SE214-62

Trước khi bật private bucket, TL cần lập và duyệt manifest chuyển đổi dữ liệu:

1. Sao lưu bảng media_files và các tham chiếu post_media_urls; liệt kê các media purpose POST đang public. Giữ nguyên các ảnh avatar/cover không thuộc scope chuyển đổi.
2. Copy object Post sang bucket PRIVATE, kiểm checksum/size qua truy cập có xác thực. Giữ nguyên media ID, tạo canonical API URL theo mẫu trên.
3. Cập nhật media_files.storage_bucket và media_files.url, rồi cập nhật các tham chiếu Post media_url tương ứng. Rà mọi tham chiếu khác tới URL cũ trước khi cutover; không xóa dữ liệu khi chưa có backup/đối chiếu.
4. Sau khi xác nhận bản private đầy đủ, bỏ các bản Post cũ khỏi đường public và purge CDN theo khả năng nhà cung cấp. Kiểm URL cũ không còn tải được khi không có quyền; không chỉ thay URL trong DB rồi để bản public còn sống.
5. Cấu hình STORAGE_PRIVATE_BUCKET và khởi động media-service. Startup từ chối nếu còn row POST có bucket null/khác bucket private. Startup kiểm canary public trả đúng byte tại delivery endpoint, rồi canary private phải bị từ chối. Endpoint sai luôn404 không được xem là chứng minh private.

Các canary chỉ là byte fixture, tên ngẫu nhiên và được xóa sau kiểm tra. MinIO dedicated private bucket gỡ policy public; S3 managed bucket phải do operator đặt private. Việc kiểm endpoint không thay quản lý ACL/CDN/provider của operator.

## CD và bằng chứng triển khai

Xem `infra/azure/release_gate.py`, `release_evidence.py` và `docs/SE214-28-CD.md`.

Publisher chỉ chạy sau CI/CD push main success, đúng repo/latest SHA và PR merged main có approval đúng head từ người khác tác giả. Ghi đè package cùng SHA bị chặn. Job dùng environment staging, cần cả flag Azure và STAGING_DEPLOY_ENABLED=true; flag staging chưa được bật trong task này.

Receipt sau publish là PENDING_VM_VERIFICATION. Chỉ xác nhận PASS khi status VM, active_revision đúng SHA và health thực tế phù hợp. Không coi upload package lên Blob là deploy thành công. Rollback code/config/JAR dùng bản trước; migration DB không tự đảo ngược.

## Đối chiếu AC

| AC | Bằng chứng trong PR | Bước thực tế còn chờ TL |
|---|---|---|
| S3, quyền Post, URL không bypass | S3PrivateWireTest, PrivateMediaTest, PrivateBucketInitializerTest, PostServiceTest, native PostMigrationPostgresTest; client/browser private media | Tạo/chốt bucket private, chuyển Post media cũ và vô hiệu URL public cũ |
| Chỉ CD main CI pass + PR reviewed/merged | Test release gate: failed CI, fork, stale SHA, direct push, thiếu approval/changes requested đều bị chặn | GitHub staging environment, OIDC, secrets và bật flag sau review |
| Secrets, SHA/URL/health/rollback | Receipt đã khử bí mật, fixture verification đúng/sai SHA; tài liệu operator | Thu status/health thật từ VM và lưu receipt PASS sau deploy |

## Tài liệu nhà cung cấp

- Supabase S3 compatibility: https://supabase.com/docs/guides/storage/s3/compatibility
- S3 public access controls: https://docs.aws.amazon.com/AmazonS3/latest/userguide/access-control-block-public-access.html

Hạ tầng vẫn native Java JAR + biến môi trường + S3. Minh có thể thay pipeline/host mà không migrate dữ liệu nếu vẫn dùng cùng database/bucket và hợp đồng API.
