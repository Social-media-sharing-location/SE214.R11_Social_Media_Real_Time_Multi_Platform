# SE214 v1.0 — Ghi chú phát hành (BẢN NHÁP)

> **Bản nháp, chưa phát hành.** Chỉ chuyển thành bản chính thức khi đủ điều kiện ở [quy trình phát hành](SE214-55-phat-hanh-v1.0.md). Các ô `⟨…⟩` điền bằng số liệu của commit được gắn tag.

| Mục | Giá trị |
|---|---|
| Phiên bản | v1.0 |
| Commit | `⟨SHA⟩` |
| Ngày phát hành | `⟨dd/mm/yyyy⟩` |
| Run CI | `⟨link run ci-cd.yml⟩` |
| Bằng chứng backend | `⟨artifact backend-release-evidence-SHA⟩` |
| Môi trường | `⟨URL production/staging⟩` |
| Ma trận hồi quy | `⟨link #90⟩` |

## Chức năng P0 trong bản phát hành

Danh sách dưới đây là các chức năng đã merge vào `main` tính đến 26/11/2026. Trước khi phát hành, đối chiếu lại với ma trận #90: dòng nào Fail hoặc chưa kiểm thì chuyển xuống mục "Hạn chế".

**Tài khoản**
- Đăng ký bằng email và số điện thoại; kiểm trạng thái tài khoản khi cấp token.
- Quên/đổi mật khẩu bằng OTP qua email.
- Giữ phiên khi refresh token gặp lỗi tạm thời.

**Địa điểm**
- Danh mục 3 lĩnh vực và Place theo chi nhánh.
- Tìm Place theo tên hoặc địa chỉ, không phân biệt dấu.
- Đề xuất Place có ảnh và ghim tọa độ trên Google Maps.
- Admin duyệt/từ chối đề xuất; bài gắn đề xuất được đăng hoặc loại theo quyết định, có thông báo khi bài bị loại.
- Trang chi tiết Place: ghim bản đồ, nút Chỉ đường, danh sách bài theo quyền xem.
- Quy tắc Place tạm đóng và đóng vĩnh viễn.

**SHARE và REVIEW**
- SHARE/REVIEW bắt buộc gắn Place hoặc đề xuất đang chờ; chế độ Công khai/Bạn bè, chỉ nâng quyền một chiều.
- Điểm REVIEW P = 50% điểm tác giả + 50% điểm cộng đồng; điểm Place trọng số log₂.
- Cooldown 30 ngày cho REVIEW mới cùng Place; SHARE và REVIEW tối đa 2 lượt sửa.
- REVIEW Bạn bè hiển thị ẩn danh, chỉ đọc với người ngoài.
- Ảnh/video bài Bạn bè được bảo vệ khi truy cập bằng URL.

**Xã hội**
- Kết bạn, theo dõi, Block; Block áp dụng xuyên module ở backend.
- Bình luận, reaction, Feed theo dõi.
- Hồ sơ cá nhân và ma trận truy cập.
- Xác minh Fanpage theo từng chi nhánh (backend).

**Vận hành**
- Rate limiting và envelope lỗi tại API Gateway, `X-Trace-Id`, giám sát.
- CI kiểm tra PR cho frontend và backend; bộ đóng gói và kiểm tra phát hành backend.

`⟨Bổ sung các PR P0 merge sau 26/11/2026, ví dụ thông báo cơ bản (#89), giao diện quản lý Fanpage (#83), nếu đã merge và Pass ở #90.⟩`

## Hạn chế (P0 chưa có hoặc chưa kiểm thử live)

Cập nhật theo trạng thái thực tế ngày phát hành. Tại 26/11/2026:

- 12 thuộc tính REVIEW, hiển thị Ưu/Nhược điểm, bộ lọc theo thuộc tính: chưa có (#78, #79, #80).
- Fanpage phản hồi REVIEW và phân quyền quản trị Fanpage: chưa có (#82). Giao diện quản lý Fanpage: đang review (#83).
- Yêu cầu tin nhắn từ người lạ/Fanpage và giao diện hộp yêu cầu: chưa có (#84, #85). Chat chưa có smoke live.
- Xử lý báo cáo vi phạm, khóa tài khoản, nhật ký quản trị: chưa có (#86).
- Thông báo cơ bản và kiểm soát quyền riêng tư: đang review (#89).
- Các chức năng chỉ có kiểm thử tự động, chưa chạy trên môi trường thật: `⟨lấy từ #90⟩`.

## Chức năng P1 chưa có trong v1.0

Gộp địa điểm trùng (#99), tranh chấp và chuyển quyền Fanpage (#100), bài quảng bá/ưu đãi/sự kiện của Fanpage (#101), dashboard quản trị nâng cao (#102), bộ lọc giá và khu vực (#105), giao diện lưu bài viết (#104). Thông báo cho tác giả REVIEW khi Fanpage tiếp quản Place (#103) đang review; chỉ đưa vào v1.0 nếu đã merge và Pass ở #90.

## Lỗi đã biết

`⟨Liệt kê từ #90, #91, #92 các lỗi còn mở tại commit phát hành, kèm mức độ và cách tránh. Không phát hành nếu còn lỗi P0 về bảo mật hoặc toàn vẹn dữ liệu.⟩`

## Kiểm tra sau deploy

`⟨Bảng kết quả mục 4 của quy trình phát hành: người kiểm tra, thời điểm, Pass/Fail.⟩`

## Rollback

Theo mục 5 của [quy trình phát hành](SE214-55-phat-hanh-v1.0.md) và mục "Rollback native" của [SE214-28-CD.md](SE214-28-CD.md). Rollback target: `⟨revision trước, hoặc "chưa có" nếu là lần deploy đầu⟩`.

## Xác nhận

PO: `⟨tên, thời điểm, link comment #96⟩` · Tech Lead: `⟨tên, thời điểm, link comment #96⟩`
