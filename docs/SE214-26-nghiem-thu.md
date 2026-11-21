# SE214-26 / GitHub #10 — Place-linked SHARE/REVIEW

## Phạm vi và căn cứ

- Issue: https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/10
- Jira: https://edison001002019.atlassian.net/browse/SE214-26
- Nhánh: `feature/10-place-linked-posts`; nền đã cập nhật đến `e3494e2`.
- Contract: `docs/sprint-0/PB-02_OpenAPI.json`; kiến trúc: `PB-01_Kien_truc_D06.md`.
- Jira đã ở In Progress khi tiếp tục triển khai. Reviewer chính: Tú.

POST legacy vẫn được nhận trong giai đoạn chuyển đổi theo contract. Không gắn Place giả cho dữ liệu cũ hoặc tự cutover frontend. SHARE typed khác thao tác repost `/share` cũ.

## Trạng thái acceptance criteria

| AC | Kết quả local | Bằng chứng / phần còn chờ |
|---|---|---|
| AC1 / AT-05 | Đạt phần backend tạo bài | Đúng một Place/Proposal, score nguyên 1–5 cho REVIEW, SHARE không có review; kiểm trạng thái Place, actor ACTIVE, chủ Proposal/media và attributes theo primary category. |
| AC2 / AT-02–04 | Đạt lưu/chặn lộ bài chờ; chưa nghiệm thu chuyển trạng thái duyệt/từ chối | Proposal PENDING tạo PENDING_PLACE; chỉ owner đọc OWNER_STATE; không xuất hiện trong profile, batch, search hoặc quyền tương tác; không ghi POST_CREATED outbox. Duyệt/từ chối, DISCARDED và notification thuộc SE214-25. |
| AC3 | Đạt các API hiện triển khai | Client không đặt authorId/type/Place qua legacy PUT; PUT typed trả 409 USE_TYPED_PATCH. Payload typed chỉ nhận trường contract; target/type không có đường cập nhật trong ticket này. PATCH sửa SHARE/REVIEW thuộc ticket riêng. |

SE214-22 / PR #22 chưa merge tại thời điểm triển khai. Test PostgreSQL dùng Proposal lưu thật theo schema migration, chưa thay thế bằng chứng tích hợp API tạo Proposal của PR đó. Không tự triển khai SE214-25.

## Hành vi và thay đổi chính

- `PlaceLinkedPostService` xử lý nghiệp vụ trong transaction; `PlaceLinkedPostRepository` dùng JdbcTemplate với schema của post-service. Giữ mapping Post legacy cho consumer hiện có.
- Place ACTIVE nhận SHARE/REVIEW; TEMPORARILY_CLOSED chỉ nhận SHARE; PERMANENTLY_CLOSED/RELOCATED từ chối tạo bài. Record không ACTIVE không nhận bài mới.
- Idempotency gắn actor + CREATE_POST + key. JSON được canonicalize theo thứ tự key; cùng payload replay cùng postId; đổi payload trả 409 IDEMPOTENCY_KEY_REUSED. PostgreSQL advisory lock và row lock bảo vệ retry/concurrency.
- REVIEW tại Place khóa cooldown, ghi ledger theo thời gian server. Xóa Post không xóa ledger. Đúng 30 ngày được tạo tiếp; một giây trước mốc bị từ chối. REVIEW chờ Proposal chưa ghi ledger xuất bản.
- POST_CREATED được ghi outbox cùng transaction cho bài đã xuất bản. Publisher gửi sau commit, xác nhận Kafka rồi đánh dấu; lỗi giữ bản ghi để retry. Delivery at-least-once; feed hiện dùng Redis ZSET theo postId, không tạo item trùng (replay có thể cập nhật thứ tự feed theo hành vi consumer cũ).
- Auth status được lấy từ auth-service qua Feign bằng actor từ context server; relationship Friend/Block được lấy từ user-service qua endpoint `/internal/users/relationship`. Endpoint nội bộ không có public Gateway route; giữ yêu cầu runtime service chỉ mở trong mạng tin cậy/loopback.
- GET typed dùng projection contract; bài chưa xuất bản chỉ trả OWNER_STATE cho tác giả. Block được kiểm trên direct/batch reads. Danh sách loại bài chưa xuất bản trước khi tính tổng/pagination. Comment/reaction access từ chối bài chờ và Place đã đóng vĩnh viễn/di chuyển.
- Gateway cho GET chi tiết Post xác thực tùy chọn, vẫn kiểm JWT nếu được gửi và gỡ header danh tính của client; GET legacy tiếp tục yêu cầu context đăng nhập. POST/PUT/batch/search vẫn được bảo vệ. CORS thêm Idempotency-Key.
- V4 mở rộng `post_media_urls.media_url` từ 255 lên 1024 để khớp media-service, không cắt hoặc xóa dữ liệu.

## Thiết kế kiểm thử

| Unit | Nguồn | Kỹ thuật | Lý do |
|---|---|---|---|
| U1 | AC1, FR-21 | Bảng quyết định | Kết quả kết hợp loại bài và businessStatus. |
| U2 | AC1, AT-05 | Phân vùng/giá trị biên | Thiếu/cả hai reference, score 0/1/5/6/phân số, privacy sai, media/attribute sai. |
| U3 | AC2, AT-02 | Bảng quyết định | Trạng thái bài + owner/viewer quyết định đường đọc và outbox. |
| U4 | AC3, contract idempotency | Kiểm thử API + cạnh tranh | Gửi trực tiếp payload giả mạo, PUT bypass; replay, payload khác và hai transaction đồng thời. |

Bảng U1 có 8 cột khả thi (4 businessStatus × 2 loại bài); cả 8 được chạy bằng `placeStatusDecisionTable`. Các trạng thái record khác ACTIVE được kiểm riêng.

| ID / quy tắc | Dữ liệu | Kỳ vọng |
|---|---|---|
| U1-R1/R2 | ACTIVE × SHARE/REVIEW | PUBLISHED |
| U1-R3 | TEMPORARILY_CLOSED × SHARE | PUBLISHED |
| U1-R4 | TEMPORARILY_CLOSED × REVIEW | 409 PLACE_CLOSED |
| U1-R5/R6 | PERMANENTLY_CLOSED × SHARE/REVIEW | 409 PLACE_CLOSED |
| U1-R7/R8 | RELOCATED × SHARE/REVIEW | 409 PLACE_CLOSED |
| U3-R1 | PENDING_PLACE + owner | OWNER_STATE, không author/media projection |
| U3-R2 | PENDING_PLACE + người khác/Admin/guest | 404; không batch/profile/search/interaction |
| U3-R3 | PENDING_PLACE + create | Không POST_CREATED, không ledger |
| U4-R1 | Cùng actor/key/payload | Một postId, một ledger/outbox |
| U4-R2 | Cùng actor/key, đổi payload | 409 IDEMPOTENCY_KEY_REUSED |
| U4-R3 | REVIEW cùng actor/Place, key khác, đồng thời | Một commit; request còn lại REVIEW_COOLDOWN |

## Kiểm chứng ngày 21/11/2026

Môi trường local: macOS arm64, Temurin Java 17.0.18, Maven 3.9.12, PostgreSQL 18.3 native. Test DB dùng schema riêng từng case rồi chỉ dọn schema do test tạo; không dùng Docker. Flyway hiện cảnh báo PostgreSQL 18 mới hơn phiên bản được công bố hỗ trợ, nhưng các test native bên dưới thực sự chạy và đạt.

```sh
JAVA_HOME="$(/usr/libexec/java_home -v 17)" \
PATH="$(/usr/libexec/java_home -v 17)/bin:$PATH" \
POST_TEST_POSTGRES_URL=jdbc:postgresql://localhost:5432/postgres \
POST_TEST_POSTGRES_USER=mhoang26ct POST_TEST_POSTGRES_PASSWORD= \
mvn package
```

Kết quả: BUILD SUCCESS toàn reactor; 590 test phát hiện, 580 pass, 10 skip theo điều kiện môi trường. Post-service có 96 test, không skip; trong đó PlaceLinkedPostPostgresTest 21 test native, PostMigrationPostgresTest 4 test native. Test auth/group PostgreSQL chưa bật trong lệnh này; không coi chúng là đã chạy.

Đã chứng minh test lỗi thật: tạm bỏ guard `isUnpublished` ở đường đọc legacy, chạy `PlaceLinkedPostPostgresTest#legacyReadAndInteractionPathsCannotExposePendingPost` → 1 failure (`Expecting code to raise a throwable`). Khôi phục guard rồi chạy lại toàn bộ package → xanh.

Log đầy đủ local (không token): `/private/var/folders/00/xpsgrlyj7vdc740lcnss8k8h0000gn/T/opencode/issue10-package.log`; log mutation: `issue10-mutation.log` cùng thư mục.

Smoke qua JAR thật có thể chạy lại sau `mvn package`:

```sh
JAVA_HOME="$(/usr/libexec/java_home -v 17)" python3 scripts/test_place_linked_posts_native.py
```

Script dùng psql/createdb/dropdb và redis-server native, tự tạo DB tên ngẫu nhiên và Redis/port riêng, khởi động Gateway/Auth/User/Post, rồi dừng đúng process và xóa đúng DB do script tạo. Dùng PGHOST/PGPORT/PGUSER/PGPASSWORD nếu local khác mặc định. Không dùng credential production.

Kết quả đã chạy: **PASS** Gateway/Auth/User/Post qua HTTP thật; actor được Gateway xác định, replay không trùng, User Block được áp dụng, owner-state và batch ẩn bài chờ, PUT typed bị từ chối. DB cuối cùng có 2 Post, 1 ledger, 1 outbox; DB/Redis test đã được dọn. Log: `/var/folders/00/xpsgrlyj7vdc740lcnss8k8h0000gn/T/issue10-native-3zd29hwm`.

## Migration và rollback

V4 là mở rộng độ dài, tương thích dữ liệu và mapping cũ; test DB sạch chạy V1–V4, DB legacy baseline V1 nhận V2–V4 và giữ ID/privacy/media cũ. Khi rollout môi trường có dữ liệu, sao lưu DB bằng pg_dump trước migration. Rollback code giữ cột varchar(1024), không tự thu hẹp vì có thể đã có URL dài. Dừng typed writes/outbox publisher trước rollback sang phiên bản chưa có publication guard. Không tự drop cột/bảng hoặc restore DB khi chỉ rollback code.

## Phần chưa nghiệm thu / cần tích hợp

- Duyệt/từ chối thực, xử lý bài chờ và notification: SE214-25; API tạo Proposal thật: SE214-22 / PR #22.
- Projection REVIEW FRIENDS ẩn danh tại Place, official Fanpage context, Rating/aggregate và PATCH sửa có bộ đếm thuộc các ticket tiếp theo. Ticket này không mở đường ẩn danh tại Place.
- URL object storage công khai là giới hạn của media-service hiện hữu. Ticket này xác minh chủ media trước ghi và không trả media của bài chờ qua Post API; chưa chứng minh ACL/thu hồi URL object storage trực tiếp. Không gọi đây là nghiệm thu bảo mật media toàn hệ thống.
- Frontend vẫn dùng POST legacy trong thời gian chuyển đổi; chưa cutover form typed hoặc nghiệm thu UI/reload cho typed Posts.
- Chưa push/mở PR/merge. Jira giữ In Progress cho đến khi có PR theo quy trình local.
