# SE214-35 / GitHub #40 — Tìm địa điểm theo tên hoặc địa chỉ

## Phạm vi và căn cứ

- Issue: https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/40
- Jira: https://edison001002019.atlassian.net/browse/SE214-35
- Nhánh: `feature/40-place-search-name-address`. Reviewer chính: Tú.
- Căn cứ: SRS v1.4 §2.4, FR-07, AT-38, NFR-09; contract `GET /api/places` trong `docs/sprint-0/PB-02_OpenAPI.json`.

Thanh tìm Place chỉ so khớp TÊN và ĐỊA CHỈ trên dữ liệu SE214. Không tìm full-text trong content SHARE/REVIEW, không gọi Google Places. Bộ lọc `minRating`, `attributeIds`, `amenityIds` thuộc ticket khác và vẫn trả 400 như trước.

## Trạng thái acceptance criteria

| AC | Kết quả | Bằng chứng |
|---|---|---|
| AC1 / AT-38 | Đạt | Từ khóa khớp tên hoặc địa chỉ, không phân biệt hoa/thường và dấu tiếng Việt. Chỉ trả Place `record_status = ACTIVE`; Place MERGED/ARCHIVED và Proposal chờ duyệt không xuất hiện. Place PERMANENTLY_CLOSED vẫn tìm thấy để đọc lịch sử, kèm `businessStatus`. |
| AC2 | Đạt | Truy vấn chỉ đọc bảng `places` và danh mục; nội dung SHARE/REVIEW chứa từ khóa không làm Place khớp. Kết quả có tên chi nhánh, địa chỉ, ghim, trạng thái và tên danh mục chính/phụ. |

## Hành vi

- `q` được tách thành từ khóa theo mọi khoảng trắng Unicode (gồm NBSP, khoảng trắng toàn góc); từ trùng chỉ tính một lần, tối đa 10 từ (vượt trả 400). Mỗi từ phải xuất hiện trong tên hoặc địa chỉ, nên `Highlands Lê Lợi` phân biệt được chi nhánh Lê Lợi với chi nhánh khác cùng tên.
- Chuẩn hóa hai phía bằng cùng biểu thức SQL: `normalize(NFC)` → `lower` → bỏ dấu tiếng Việt (gồm `đ/Đ`). Bảng bỏ dấu có cả chữ hoa nên vẫn đúng trên database collation `C`, nơi `lower()` chỉ xử lý ASCII.
- So khớp bằng `strpos`, nên `%`, `_`, `\` được hiểu nguyên văn.
- Thứ tự xác định (NFR-09): tên trùng khớp cụm từ → tên bắt đầu bằng cụm từ → tên chứa cụm từ → địa chỉ chứa cụm từ → các từ nằm rải rác; sau đó theo tên và `id`. Không có `q` thì giữ thứ tự cũ theo tên và `id`.
- Response bổ sung `primaryCategory {id, name}` và `secondaryCategories [{id, name}]` cho cả danh sách và chi tiết Place. Các trường cũ (`primaryCategoryId`, `secondaryCategoryIds`, `location`...) giữ nguyên nên client hiện có không bị ảnh hưởng.

## Thiết kế kiểm thử

| Nhóm | Kỹ thuật | Nội dung |
|---|---|---|
| Khớp tên/địa chỉ | Phân vùng tương đương | Chỉ tên, chỉ địa chỉ, từ khóa trộn tên + địa chỉ, đảo thứ tự từ, Place không có địa chỉ. |
| Chuẩn hóa | Phân vùng | Chữ hoa/thường, có/không dấu, `Đ`, chuỗi Unicode tổ hợp (NFD), NBSP và khoảng trắng toàn góc. |
| Quyền xem | Bảng quyết định | ACTIVE, TEMPORARILY_CLOSED, PERMANENTLY_CLOSED hiển thị; MERGED, ARCHIVED, Proposal PENDING bị loại. |
| Ngoài phạm vi | Ca âm | Từ khóa chỉ có trong content SHARE/REVIEW không trả Place. |
| Kết quả | Kiểm tra trường | Địa chỉ, ghim, tên danh mục chính/phụ theo thứ tự id. |
| Thứ tự, phân trang | Giá trị biên | Xếp hạng 5 mức, `page/size`, `totalElements`, lọc `categoryId` kết hợp `q`. |
| Đầu vào | Giá trị biên | `q` trống, 10/11 từ khóa, 200/201 ký tự, ký tự đại diện của LIKE. |

## Kết quả kiểm thử

- `post-service` với PostgreSQL 16 thật (biến môi trường như CI): 158 test, 0 fail, 0 skip. Trong đó `PlaceSearchPostgresTest` 24 test, `PlaceQueryServiceTest` 4 test; test Place cũ trong `PostMigrationPostgresTest` vẫn đạt.
- Chạy lại `PlaceSearchPostgresTest` trên database tạo với `LC_COLLATE/LC_CTYPE = 'C'`: 24/24 đạt.

## Còn chờ

- Đo p50/p95 của Search sau khi có seed đủ lớn (NFR-09). Truy vấn hiện quét tuần tự bảng `places`; khi cần có thể thêm cột tìm kiếm đã chuẩn hóa và index trigram.
- Frontend chưa có màn hình tìm Place; khi tích hợp có thể dùng trực tiếp tên danh mục trong response.
