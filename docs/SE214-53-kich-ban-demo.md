# SE214-53 / GitHub #94 — Kịch bản demo và slide nghiệm thu

- Jira: [SE214-53](https://edison001002019.atlassian.net/browse/SE214-53) · Issue: [#94](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/94)
- Người phụ trách: Trường Sơn (PO, `@robinson1712`). Reviewer chính: Tú (`@NguyenAnhTuM10`); phụ: Thiên Sơn (`@BoyinGlasses`), Tiến Sơn (`@Jandz01`).
- Phụ thuộc: kiểm thử hồi quy [#90](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/90), môi trường production Azure [#93](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/93).
- Slide: [SE214-53-slide-nghiem-thu.md](SE214-53-slide-nghiem-thu.md).
- Trạng thái: **bản chuẩn bị ngày 26/11/2026**. Bảng trạng thái ở mục 2 phải được cập nhật lại vào ngày T-1 (xem checklist mục 7); chỉ được trình bày "chạy được" những dòng đã đối chiếu lại.

## 1. Nguyên tắc trình bày

1. Chỉ demo chức năng đã merge vào `main`, có bằng chứng kiểm thử, và chạy được trên môi trường demo ngày hôm đó. Chức năng còn ở PR mở hoặc chưa làm thì nói rõ là **chưa có**, không mô phỏng.
2. Mỗi bước demo nêu rõ tầng bằng chứng: **Live** (chạy trên môi trường thật trong buổi), **Auto** (chỉ có kiểm thử tự động/CI), **Chưa có**.
3. Chat chỉ demo khi smoke live đạt (AC của issue). Nếu không, chuyển sang slide giới hạn.
4. Không đưa dữ liệu thật của người dùng vào demo; chỉ dùng tài khoản và dữ liệu seed ở mục 4.

## 2. Trạng thái chức năng tại `main` (`ff31859`, 26/11/2026)

| Luồng | P | Trạng thái | Tầng | Bằng chứng |
|---|---|---|---|---|
| Đăng ký / đăng nhập / quên mật khẩu OTP | P0 | Đã merge | Auto | PR #21, #23 |
| Tìm Place theo tên/địa chỉ không dấu | P0 | Đã merge | Auto | `docs/SE214-35-nghiem-thu.md` |
| Đề xuất Place có ảnh + ghim Google Maps | P0 | Đã merge | Auto | PR #22, #32 |
| Admin duyệt/từ chối đề xuất, xử lý bài chờ | P0 | Đã merge | Auto | `docs/SE214-25-nghiem-thu.md` |
| Trang Place, ghim, nút Chỉ đường | P0 | Đã merge | Auto (Maps key thật chưa kiểm live) | PR #55 |
| SHARE/REVIEW, Công khai/Bạn bè, nâng quyền 1 chiều | P0 | Đã merge | Auto | PR #60, #74 |
| Chấm điểm cộng đồng P = 50% A + 50% C, điểm Place log₂ | P0 | Đã merge (BE + UI) | Auto | PR #63, #108 |
| Cooldown REVIEW 30 ngày, SHARE/REVIEW tối đa 2 lượt sửa | P0 | Đã merge | Auto | PR #53, #70 |
| REVIEW Bạn bè ẩn danh, chỉ đọc với người ngoài | P0 | Đã merge | Auto | PR #74 |
| Kết bạn, theo dõi, Block xuyên module | P0 | Đã merge | Auto | PR #61, #64 |
| Bảo vệ ảnh/video bài Bạn bè qua URL | P0 | Đã merge | Auto | `docs/SE214-62-nghiem-thu.md` |
| Bình luận, Reaction, Feed Follow | P0 | Đã merge | Auto | `docs/SE214-65-nghiem-thu.md`, `docs/SE214-74-nghiem-thu.md` |
| Place tạm đóng / đóng vĩnh viễn | P0 | Đã merge | Auto | PR #69 |
| Xác minh Fanpage theo chi nhánh (backend) | P0 | Đã merge | Auto | PR #54 |
| Giao diện quản lý Fanpage | P0 | **PR mở** (#109) | Chưa có trên `main` | #83 |
| Fanpage phản hồi REVIEW | P0 | **Chưa có** | — | #82 |
| 12 thuộc tính / Ưu–Nhược điểm / bộ lọc thuộc tính | P0 | **Chưa có** | — | #78, #79, #80 |
| Thông báo cơ bản + quyền riêng tư | P0 | **PR mở** | Chưa có trên `main` | #89 |
| Chat và hộp yêu cầu tin nhắn | P0 | **Chưa có** phần yêu cầu tin nhắn; chat cơ bản chưa có smoke live | Chỉ demo khi smoke live đạt | #84, #85, #87 |
| Báo cáo vi phạm, khóa tài khoản, nhật ký quản trị | P0 | **Chưa có** | — | #86 |
| Môi trường production Azure | P0 | **Chưa có** | — | #93 |
| Gộp Place trùng, tranh chấp Fanpage, bài quảng bá, dashboard nâng cao | P1 | **Chưa có** | Chỉ nêu trong slide giới hạn | #99–#102 |
| Thông báo cho tác giả REVIEW khi Fanpage tiếp quản Place | P1 | **PR mở** | Chưa có trên `main` | #103 |

## 3. Môi trường demo

| Mức | Môi trường | Khi nào dùng | Điều kiện sẵn sàng |
|---|---|---|---|
| A (chính) | Production/staging Azure + frontend Cloudflare Workers | Khi #93 đã deploy, smoke lại 5 luồng chính đạt ở T-1 | Health check toàn bộ service đạt; Maps key đã giới hạn referrer theo domain production; tài khoản seed đã tạo |
| B (dự phòng) | Stack native trên máy trình chiếu (`infra/no-docker/scripts/Start.ps1`, dữ liệu cloud demo của nhóm) | Môi trường A lỗi trước hoặc trong buổi | `Doctor.ps1` đạt; `.runtime/env.ps1` và `frontend-web/.env.local` đã cấu hình; đã khởi động và chạy thử luồng 1–3 ngay trước buổi |
| C (dự phòng cuối) | Video quay sẵn luồng 1–8 trên A hoặc B, cộng fixture kết nối frontend (`frontend-web/tests/CONNECTED_FIXTURE.md`) | Cả A và B lỗi | Video đã kiểm tra phát được offline; khi dùng fixture phải nói rõ đây là dữ liệu fixture, **không** phải backend thật |

Phương án theo lỗi cụ thể:

- **Google Maps lỗi** (key, billing, mạng): trang Place vẫn hiện tên, địa chỉ, tọa độ đã lưu và REVIEW; bộ chọn ghim có thông báo lỗi và nút thử lại, giữ giá trị đã chọn. Bước đề xuất Place chuyển sang dùng đề xuất seed đã có ghim (P-02 ở mục 4) và mở slide ảnh chụp bộ chọn ghim.
- **Chat lỗi hoặc chưa có smoke live đạt**: bỏ bước Chat, nói rõ trong slide giới hạn.
- **Một service backend lỗi giữa buổi**: chuyển sang môi trường B nếu đã khởi động sẵn; nếu không, chuyển sang video của bước đó.
- **Mất mạng**: video (mức C).

## 4. Dữ liệu seed

Tạo qua UI/API trên môi trường demo trước buổi (T-1). Không dùng email thật của thành viên; dùng hộp thư demo của nhóm. Mật khẩu chỉ lưu trong kênh nội bộ của nhóm, không ghi vào repo.

| Mã | Dữ liệu | Mục đích |
|---|---|---|
| U-ADMIN | Tài khoản Admin (tạo bằng `ADMIN_BOOTSTRAP_TOKEN` một lần, sau đó xóa token khỏi cấu hình) | Duyệt đề xuất, duyệt xác minh Fanpage |
| U-AN | Người dùng An | Tác giả chính: đề xuất Place, SHARE/REVIEW |
| U-BINH | Người dùng Bình, **bạn bè** của An | Xem REVIEW Bạn bè đầy đủ |
| U-CHI | Người dùng Chi, chỉ **theo dõi** An | Thấy REVIEW Bạn bè ở dạng ẩn danh, chỉ đọc |
| U-DUNG | Người dùng Dũng, đã **Block** An | Không thấy nội dung của An |
| U-OWNER | Chủ Fanpage "Cà phê Góc Sân" | Gửi xác minh Fanpage |
| PL-01 | Place có sẵn "Cà phê Góc Sân" (danh mục cafe), có tọa độ | Trang Place, REVIEW, chấm điểm |
| PL-02 | Place thứ hai để tìm kiếm không dấu ("Bun cha" ↔ "Bún chả") | Tìm kiếm |
| P-01 | 2 REVIEW Công khai và 1 REVIEW Bạn bè của An tại PL-01, kèm 2–3 lượt chấm điểm cộng đồng của Bình/Chi | Điểm Place, ẩn danh |
| P-02 | 1 đề xuất Place của An đang chờ, có ảnh và ghim, kèm 1 SHARE chờ | Dự phòng cho bước đề xuất khi Maps lỗi |
| F-01 | Fanpage "Cà phê Góc Sân" của U-OWNER, đơn xác minh PL-01 đang chờ | Bước Fanpage |

## 5. Kịch bản (khoảng 25 phút)

| # | Bước | Người trình bày (đề xuất) | Thao tác | Kết quả cần thấy | AC/AT |
|---|---|---|---|---|---|
| 0 | Mở đầu | Trường Sơn | Slide 1–3: bài toán, phạm vi P0, vai trò thành viên | — | — |
| 1 | Đăng nhập | Thiên Sơn | Đăng nhập An trên tab 1, Bình tab 2, Chi tab 3 (cửa sổ ẩn danh riêng) | Ba phiên độc lập | FR đăng nhập |
| 2 | Tìm Place | Trường Sơn | Tìm "bun cha" | Ra PL-02 dù gõ không dấu | AT-38 |
| 3 | Đề xuất Place + ghim Maps | Trường Sơn | An tạo đề xuất mới có ảnh, chọn ghim, đăng 1 SHARE chờ | Đề xuất ở trạng thái chờ; SHARE chưa hiện công khai | AT-01, AT-41 |
| 4 | Admin duyệt | Hoàng | U-ADMIN duyệt đề xuất | Place mới có trang, SHARE chờ được đăng | AT-02–04, AT-22 |
| 5 | Trang Place, chỉ đường | Thiên Sơn | Mở PL-01: ghim, nút Chỉ đường, danh sách bài | Bản đồ đúng tọa độ; nếu Maps lỗi thì hiện địa chỉ + tọa độ | AT-42–46 |
| 6 | SHARE / REVIEW | Thiên Sơn | An đăng REVIEW Công khai tại PL-01, sửa 1 lần | Hiển thị số lượt sửa còn lại | AT-05, AT-47 |
| 7 | Rating 50/50 | Tú | Bình chấm điểm cộng đồng REVIEW của An | Điểm REVIEW và điểm Place cập nhật theo công thức | AT-10–14 |
| 8 | Privacy | Tú | Mở REVIEW Bạn bè của An bằng Bình, Chi, Dũng | Bình thấy đủ; Chi thấy ẩn danh chỉ đọc; Dũng không thấy | AT-06–09, AT-30, AT-37 |
| 9 | Thuộc tính | Tú | **Không demo** — chưa có (#78–#80). Nêu trong slide giới hạn | — | AT-25–29 |
| 10 | Fanpage | Hoàng | U-ADMIN duyệt đơn xác minh F-01 | Fanpage thành chính thức của PL-01; một Place không có 2 Fanpage chính thức. Màn hình quản lý Fanpage chỉ demo nếu #109 đã merge | AT-31, AT-32 |
| 11 | Thông báo | Trường Sơn | Chỉ demo nếu #89 đã merge: An xem thông báo duyệt đề xuất và bài chờ đã đăng | Thông báo đúng người nhận | FR-03, FR-06 |
| 12 | Chat | Minh | Chỉ demo nếu smoke live chat đạt ở T-1 | Tin nhắn realtime 2 chiều | AT-35, AT-36 |
| 13 | Kiểm thử và hạ tầng | Tiến Sơn, Minh | Slide kết quả CI/kiểm thử hồi quy (#90), kiến trúc triển khai (#93) | Số liệu lấy từ run CI của commit được tag | — |
| 14 | Giới hạn và kế hoạch | Trường Sơn | Slide giới hạn P0/P1 | — | — |

Phân công người trình bày ở trên là **đề xuất** theo vai trò trong dự án; PO và TL xác nhận trong buổi họp chuẩn bị (mục 7). Mỗi bước có một người dự phòng là người viết code của bước đó.

## 6. Vai trò thành viên

| Thành viên | Vai trò dự án | Phần trình bày đề xuất |
|---|---|---|
| Trường Sơn (`@robinson1712`) | PO | Mở đầu, tìm/đề xuất Place, thông báo, giới hạn |
| Tú (`@NguyenAnhTuM10`) | Tech Lead / Scrum Master | Chấm điểm, quyền riêng tư, kiến trúc |
| Hoàng (`@MHoang26ct`) | Developer | Duyệt đề xuất, Fanpage |
| Thiên Sơn (`@BoyinGlasses`) | Developer (Frontend) | Đăng nhập, trang Place, SHARE/REVIEW |
| Minh (`@BlueSilhouette26`) | DevOps | Triển khai, Chat (nếu đạt) |
| Tiến Sơn (`@Jandz01`) | PM / BA / QA | Kết quả kiểm thử, điều phối thời gian |

## 7. Checklist chuẩn bị

**T-3 (04/12/2026)**

- [ ] Đối chiếu lại bảng mục 2 với `main`: issue/PR nào đã merge, bằng chứng nào mới.
- [ ] Chốt môi trường A (#93) hoặc quyết định dùng B làm chính.
- [ ] Họp 15 phút xác nhận người trình bày và người dự phòng.

**T-1 (06/12/2026)**

- [ ] Tạo dữ liệu seed mục 4 trên môi trường dùng thật; chạy thử toàn bộ kịch bản một lần, bấm giờ.
- [ ] Smoke live Chat; ghi kết quả. Không đạt thì xóa bước 12 khỏi slide demo.
- [ ] Quay video luồng 1–8 (mức C).
- [ ] Cập nhật số liệu slide 9 theo run CI của commit sẽ gắn tag v1.0 (#96).

**Ngày demo**

- [ ] Health check môi trường 30 phút trước; khởi động sẵn môi trường B.
- [ ] Mở sẵn 3 cửa sổ trình duyệt độc lập cho An/Bình/Chi và 1 cho Admin.
- [ ] Tắt thông báo hệ điều hành, đóng ứng dụng có dữ liệu cá nhân.
