# SE214-12 — Biên bản rà hợp đồng API G1

**Sprint 0 · Mốc hồ sơ 16/11/2026 · Phiên bản review 0.1.0**

**Tệp đi kèm:** [PB-02_OpenAPI.json](PB-02_OpenAPI.json) (tên gốc trên Jira: `SE214-12-OpenAPI.json`) · OpenAPI 3.1.1, 15 path, 18 thao tác. D-06 mở rộng `post-service`, giữ REST/JSON qua API Gateway hiện có. [SE214-12](https://edison001002019.atlassian.net/browse/SE214-12) · [SE214-11](https://edison001002019.atlassian.net/browse/SE214-11) · [SE214-13](https://edison001002019.atlassian.net/browse/SE214-13)

## Đối chiếu AC

| Tiêu chí | Nội dung bàn giao |
| --- | --- |
| Request/response và enum | Tìm/xem/lọc Place, bài tại Place, điểm/thuộc tính, tạo/duyệt Proposal, đăng/sửa SHARE và REVIEW, đọc và upsert điểm. Có đường dẫn login để chỉ rõ nguồn JWT. Response dùng envelope `success/message/data/timestamp`. |
| Phân quyền và lỗi | Guest hoặc JWT tùy method/route, backend kiểm User/Admin và quyền trên tài nguyên. `Error.code` là trường bổ sung của API mới. Client cũ có thể tiếp tục đọc `message`. Error schema và ví dụ gắn theo HTTP status. |
| Privacy và tình huống biên | REVIEW FRIENDS ẩn danh chỉ tại Place. Điểm nguyên 1–5. Place tạm đóng cho SHARE và từ chối REVIEW mới. Place đóng vĩnh viễn cho đọc lịch sử theo quyền và từ chối tạo/sửa/chấm điểm/tương tác mới. Payload sai cấu trúc nằm ở `x-schema-test-cases`, hành vi theo actor/trạng thái ở `x-runtime-acceptance`. |
| Tương thích Post legacy | Đã đối chiếu tĩnh với DTO, Entity và Controller tại `af4b3aa795b572fec868a1230e67a6be6e71bdf7`. Ví dụ Post PRIVATE không có Place vượt kiểm tra schema cả chiều ghi cũ và đọc. SE214-13 chạy AT-39 trên DB đã migration. |
| Kiểm tra hợp đồng | Ngày 17/11/2026, kiểm tra schema OpenAPI Initiative, toàn bộ tham chiếu nội bộ, tham số đường dẫn và các ví dụ. **51/51 ví dụ OpenAPI và 18/18 ca kiểm tra schema** đúng kết quả kỳ vọng. Các ca backend tích hợp nằm trong kế hoạch nghiệm thu của ticket liên quan. |

## Ví dụ cần FE/BE dùng chung

| Kịch bản | Payload hoặc trạng thái | Kỳ vọng |
| --- | --- | --- |
| Privacy | Stranger xem REVIEW FRIENDS bằng `GET /api/places/{id}/posts` | `200 ANONYMOUS_READ_ONLY`, author null, quyền tương tác false, không kèm user ID hoặc URL media riêng tư. Cùng actor gọi Post trực tiếp nhận 404. |
| Privacy | Owner yêu cầu PUBLIC → FRIENDS sau khi xuất bản | `409 VISIBILITY_DOWNGRADE_NOT_ALLOWED`. FRIENDS → PUBLIC hợp lệ nếu quyền và trạng thái Place cho phép. |
| Rating | User có quyền gửi `{"score":5}`, sau đó đổi thành 3 | Upsert một bản ghi, số người chấm giữ nguyên ở lần đổi. Điểm 6 hoặc 4.5 bị từ chối. Tác giả tự chấm nhận `403 SELF_RATING_NOT_ALLOWED`. |
| Place | Place `TEMPORARILY_CLOSED`, gửi cùng địa điểm với hai loại bài | SHARE được tạo, REVIEW mới nhận `409 PLACE_CLOSED`. Với `PERMANENTLY_CLOSED`, đọc lịch sử vẫn được theo quyền, ghi mới bị chặn. |
| Legacy | Post cũ có `id`, `privacy: PRIVATE`, `mediaUrls`, không có `placeId` | Owner đọc lại bằng GET và JWT với dữ liệu/ID/quyền cũ. Người ngoài vẫn bị từ chối. Dùng AT-39 xác nhận sau migration. |

## Các thay đổi cần đối chiếu trước khi merge

- **Gateway:** route mới cho Places/Proposals/Reviews/Shares về `post-service`. Allowlist GET có thể đọc công khai theo method. JWT hợp lệ được giữ context khi đọc tùy người xem. Cho phép `Idempotency-Key` trong CORS cho các mutation mới. [Gateway hiện hành](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/blob/af4b3aa795b572fec868a1230e67a6be6e71bdf7/infra/api-gateway/src/main/resources/application.yml) · [JWT filter](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/blob/af4b3aa795b572fec868a1230e67a6be6e71bdf7/infra/api-gateway/src/main/java/com/socialapp/gateway/filter/JwtAuthenticationFilter.java)
- **Frontend:** adapter phân biệt `PostFull`, `AnonymousReview`, trạng thái của bài chờ và `LegacyPost`. Nhánh legacy giữ `id/authorId/privacy/mediaUrls`. Nhánh mới dùng `postId/author/visibility` và tham chiếu `mediaIds` lấy từ kết quả upload. [DTO tạo Post cũ](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/blob/af4b3aa795b572fec868a1230e67a6be6e71bdf7/services/post-service/src/main/java/com/socialapp/post/dto/CreatePostRequest.java) · [DTO upload](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/blob/af4b3aa795b572fec868a1230e67a6be6e71bdf7/services/media-service/src/main/java/com/socialapp/media/dto/UploadResponse.java)
- **Backend:** giữ POST/PUT legacy trong giai đoạn tương thích. PATCH dành cho bài mới, không đi vòng bộ đếm BR-44/45 qua PUT. Khi có `attributes` ở PATCH REVIEW, thay toàn bộ tập câu trả lời hiện hành; bỏ field để giữ nguyên. Kiểm trùng theo `attributeId`, tính phù hợp category và trạng thái với DB. [Controller hiện hành](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/blob/af4b3aa795b572fec868a1230e67a6be6e71bdf7/services/post-service/src/main/java/com/socialapp/post/controller/PostController.java)
- **Quy ước đề xuất để review:** `Idempotency-Key`, `expectedVersion`, `accessMode`, tên query filter, thao tác quản trị `PATCH /api/places/{id}` và map HTTP status. Nhóm dùng 409 cho xung đột trạng thái và 422 cho payload sai quy tắc. Giữ FR/BR/AT của SRS khi chỉnh hình dạng wire.

**Xác nhận trước merge:** Hoàng review contract và migration với Tú. Thiên Sơn xác nhận mapping DTO phía FE. Ghi ba xác nhận kèm phiên bản OpenAPI hoặc link PR ở SE214-12. Chốt SE214-11 bằng xác nhận D-06 của Tú.

**Nguồn** — `Baocaotiendo.pdf`, bảng 1.5 tr. 9 và bảng 1.15 tr. 29. `SE214_SRS_Hoan_Thien.docx`, §8.1–8.6, §9.1–9.9, §11 và phụ lục A. [OpenAPI 3.1.1](https://spec.openapis.org/oas/v3.1.1.html) · [Schema OpenAPI 3.1](https://spec.openapis.org/oas/3.1/schema/2026-11-05)
