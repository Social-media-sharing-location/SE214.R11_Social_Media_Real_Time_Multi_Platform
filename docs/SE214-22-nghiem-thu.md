# SE214-22 — Đề xuất địa điểm có ảnh và ghim tọa độ

## Phạm vi và cách dùng

Backend trong post-service, dùng bảng V2 hiện có; không sửa migration đã chạy. Upload ảnh bằng `POST /api/media/upload?purpose=POST`, rồi dùng ID trả về trong `imageIds`. Category phải tồn tại (danh mục thuộc SE214-21). Không cần triển khai S3/CD mới để sử dụng API này.

`POST /api/place-proposals` yêu cầu JWT qua Gateway và header `Idempotency-Key` (1–128 ký tự). Ví dụ body:

```json
{"name":"Quán A","primaryCategoryId":"cafe","imageIds":["ID_ANH_DA_UPLOAD"],"address":"268 Lý Thường Kiệt","latitude":10.7735,"longitude":106.659}
```

Địa chỉ hoặc đủ cặp tọa độ là bắt buộc. Vĩ độ [-90,90], kinh độ [-180,180], số hữu hạn. Tên sau khi loại khoảng trắng đầu/cuối tối đa 255 ký tự theo schema DB. Nhận 1–20 ảnh duy nhất, ảnh phải tồn tại, thuộc người gửi, MIME jpeg/png/gif/webp. Danh mục phụ không được trùng danh mục chính. Chưa xác minh được media thì từ chối, không lưu đề xuất nửa chừng.

`GET /api/place-proposals/{id}` dành cho tác giả hoặc Admin. `GET /api/place-proposals?page=0&size=20` là hàng chờ Admin, size tối đa 100. Kết quả gồm imageIds, địa chỉ, tọa độ, danh mục và createdAt. Media metadata/URL lấy bằng API media hiện có. Hai GET là bổ sung để truy vết khi nghiệm thu; duyệt/từ chối thuộc SE214-25, giao diện ghim bản đồ thuộc SE214-23.

Tạo mới luôn PENDING, placeId rỗng. Không tạo Place, không cấp quyền sở hữu, không phát sự kiện xuất bản. Gửi lại cùng khóa/cùng body trả snapshot cũ; cùng khóa/khác body trả 409. Khóa được phân biệt theo người dùng, xử lý trong cùng transaction với đề xuất và ảnh.

## Sửa review của Tú

- Xác minh media trước transaction ghi, không giữ connection hoặc khóa idempotency khi chờ Feign. `create` là facade không có annotation transaction, gọi từ controller không mở transaction; chỉ phần ghi dùng TransactionTemplate. Không dùng NOT_SUPPORTED vì synchronization mặc định vẫn có thể giữ connection sau SELECT replay. Test kiểm cả transaction, synchronization và connection binding tại lúc gọi media. Không gọi song song hoặc thêm dependency.
- Replay đã commit được đọc trước khi gọi media, nên vẫn trả snapshot khi media-service không khả dụng. Sau xác minh ảnh, transaction vẫn INSERT ON CONFLICT + SELECT FOR UPDATE rồi kiểm lại hash/snapshot để chống tạo trùng khi các request chạy đồng thời. Lỗi ghi DB rollback cả proposal và khóa; lỗi media chưa tạo khóa nên có thể retry cùng key.
- Hàng chờ Admin tải proposal và batch hai bảng con: 3 SELECT cho trang có dữ liệu, 1 SELECT cho trang rỗng; số query không tăng theo số đề xuất. Dữ liệu ảnh/danh mục vẫn phân biệt theo proposal, có sắp thứ tự và phân trang như trước.
- H2 lấy version từ Spring Boot BOM. Không thay workflow/validator trong lượt sửa review; góp ý tách thay đổi luật branch vốn có trong PR cần chốt riêng trước merge.

Giới hạn: xác minh media và DB là hai hệ thống, chưa có transaction phân tán để ngăn ảnh bị xóa ngay sau khi xác minh. Lượt sửa này bảo toàn hợp đồng kiểm ảnh và giảm thời gian giữ khóa DB, không tự thêm giao thức khóa/xóa ảnh liên dịch vụ.

## Đối chiếu AC và bằng chứng

| AC | Triển khai | Kiểm thử |
|---|---|---|
| Ảnh bắt buộc, địa chỉ và/hoặc ghim | Kiểm ảnh, owner, MIME; kiểm địa chỉ/cặp tọa độ trước khi ghi | ProposalApiTest: thiếu/trùng/quá nhiều ảnh, ảnh người khác/video/media lỗi, địa chỉ hoặc ghim |
| Chờ duyệt, chưa công khai và không cấp owner | INSERT PENDING, không ghi bảng places hay quyền sở hữu | persistsPendingWithTraceableImagesAndNoPublicPlace; httpCreatesPendingAndAllowsAdminToReadEvidence |
| Từ chối tọa độ lỗi; Admin truy vết | Kiểm hữu hạn/miền/cặp; API đọc tác giả/Admin | rejectsIncompleteOutOfRangeAndNonFiniteCoordinatesEvenWithAddress; hidesOtherUsersProposalAndProtectsAdminQueue |
| Hợp đồng API khi retry | Transaction + khóa duy nhất post_idempotency | ProposalPostgresTest: replay, conflict, concurrent retries trên PostgreSQL với migration thật |

## Chạy kiểm tra

```sh
mvn -B -pl services/post-service,infra/api-gateway -am test
python .github/scripts/test_validate_pr.py -v
```

PostgreSQL: đặt POST_TEST_POSTGRES_URL, POST_TEST_POSTGRES_USER, POST_TEST_POSTGRES_PASSWORD rồi chạy Maven. Mỗi test dùng schema tạm riêng, chạy Flyway thật rồi xóa schema; không sử dụng schema ứng dụng. CI đã cấu hình database kiểm thử riêng. H2 dùng cho các kiểm thử API nhanh; PostgreSQL kiểm hợp đồng SQL, JSONB và tính đồng thời.

Nhánh theo yêu cầu: SE214-22. Validator CI nhận nhánh mã Jira nếu PR dẫn đúng URL issue; các quy tắc nhánh/GitHub Issue cũ vẫn giữ nguyên.

## Kết quả lần triển khai đầu, trước sửa review (21/11/2026)

- `mvn -o -B test`: BUILD SUCCESS, toàn reactor; 554 test được phát hiện, 533 chạy đạt, 21 bỏ qua theo điều kiện môi trường PostgreSQL/native.
- `ProposalApiTest`: 11 test chạy, 0 failure, 0 error, 0 skip.
- Quy tắc PR: 5/5; cổng merge: 6/6.
- Review độc lập: đã sửa và kiểm lại lỗi tên vượt 255 ký tự và media 404 bị circuit breaker bọc; không còn lỗi chặn trong phạm vi đã rà.
- PostgreSQL thật (13 test proposal, migration/JSONB/concurrency) chạy trên CI; xem tab Checks/Actions của PR để lấy kết quả cho SHA tương ứng. Kết quả tại máy chưa thay thế bước này.
