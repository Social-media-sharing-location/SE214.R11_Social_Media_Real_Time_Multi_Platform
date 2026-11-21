# SE214-20 — Quên/đổi mật khẩu bằng OTP email

## Phạm vi và cấu hình đã chốt

Ngày 21/11/2026, PM xác nhận dùng baseline SRS: OTP hiệu lực **10 phút**, tối đa **5 lần nhập sai**. Các giá trị này là mặc định trong application.yml, có thể ghi đè bằng PASSWORD_RESET_OTP_TTL và PASSWORD_RESET_MAX_ATTEMPTS. Đúng thời điểm expiresAt đã coi là hết hạn; lần sai thứ 5 trả 429, mã đúng sau khi hết lượt vẫn bị chặn.

SMTP_HOST, SMTP_PORT (587 mặc định), SMTP_USERNAME, SMTP_PASSWORD, PASSWORD_RESET_FROM cần cấu hình qua môi trường hoặc .runtime/env.ps1 riêng. SMTP_AUTH và SMTP_STARTTLS mặc định true; TLS được yêu cầu khi bật STARTTLS. Không commit credentials. Thiếu SMTP hoặc policy không hợp lệ thì chỉ reset trả 503, đăng nhập hiện có vẫn hoạt động. Common.ps1 và Azure packager chuyển các khóa này riêng cho auth-service.

Ví dụ cấu hình không có bí mật:

```powershell
PASSWORD_RESET_OTP_TTL = "10m"
PASSWORD_RESET_MAX_ATTEMPTS = "5"
PASSWORD_RESET_FROM = "dia-chi-gui-da-xac-minh"
SMTP_HOST = "smtp-cua-nhom"
SMTP_PORT = "587"
SMTP_AUTH = "true"
SMTP_STARTTLS = "true"
```

## Luồng người dùng và API

Tại màn hình đăng nhập, chọn “Quên mất rồi?”, nhập email, nhận mã, nhập OTP và mật khẩu mới. Giao diện hiển thị lỗi cấu hình/mã sai/quá lượt, giữ dữ liệu để thử lại, chặn gửi lặp trong lúc đang xử lý và xóa OTP/mật khẩu sau thành công. Form reset không kích hoạt form login bên ngoài. Không lưu OTP/mật khẩu mới trong browser storage.

- POST /api/auth/password-reset/request với {"email":"email-da-dang-ky"}: trả 202 với thông báo chung cho email đúng định dạng, không chờ lookup account, BCrypt hoặc SMTP. Chỉ gửi mail cho account ACTIVE tồn tại. Email khớp cách đăng ký/đăng nhập hiện hành, không tự đổi chữ hoa/thường riêng reset. Thiếu cấu hình toàn chức năng vẫn trả 503 như nhau cho mọi email; lỗi SMTP riêng từng người nhận không đổi phản hồi HTTP.
- POST /api/auth/password-reset/confirm với {"email":"email-da-dang-ky","otp":"ma-6-chu-so","newPassword":"mat-khau-moi"}: trả 200 khi đổi xong; 400 khi mã sai/hết hạn/đã dùng hoặc input không hợp lệ; 429 khi hết lượt thử.
- Hai route được mở công khai đúng đường dẫn tại Gateway; vẫn qua rate limiter auth hiện có.
- Mỗi tài khoản nhận tối đa một email trong một cửa sổ hiệu lực OTP. Xin lại trong thời gian này không cấp mã mới và không reset số lần sai. Sau khi mã hết hạn có thể xin lại.
- Giới hạn tiếp nhận 3 request/email/phút, áp dụng trước lookup cho cả email không tồn tại và các biến thể chữ hoa/thường. Lưu khóa SHA-256; bản đồ tối đa 10.000 khóa, hết hạn sau 60 giây. Gateway giữ nguyên Redis rate limit theo IP hiện có (mặc định 1 request/giây, burst 5 cho auth). Giới hạn email hiện theo từng auth instance; khi tăng số instance cần dùng Redis chung. Request bị chặn theo email hoặc đầy queue vẫn trả cùng 202 để không tạo kênh dò account.
- Worker nền có 2 thread và queue tối đa 128; khi đầy không chạy fallback trên HTTP thread. Request đã nhận có thể mất khi tiến trình restart; người dùng có thể xin lại sau khi mã trước hết hạn. Đây là hàng đợi trong RAM, chưa phải cơ chế giao mail bền vững.
- Mật khẩu mới khác mật khẩu cũ, ít nhất 8 ký tự và tối đa 72 byte UTF-8 phù hợp BCrypt; không tự đăng nhập sau reset.

## Lưu trữ và tính nhất quán

Bảng password_reset_otps được Flyway V3 quản lý tương thích main đã chuyển sang ddl-auto=validate; giữ nguyên row từ runtime cũ nếu bảng đã tồn tại. Cloud-free chạy Flyway và JPA cùng schema sma_auth. Mỗi account một row, chỉ lưu hash BCrypt, expiresAt, failedAttempts và used. Khóa riêng row account bằng native FOR UPDATE trước khi đọc/ghi OTP. Hai confirm đồng thời chỉ một giao dịch thành công. Counter sai được commit qua exception OTP riêng; lỗi DB/encoder khi tạo mã rollback.

Lookup account, hash BCrypt và lưu OTP chạy trong worker. TransactionTemplate kết thúc transaction, commit và trả connection trước khi gửi SMTP. SMTP lỗi chỉ log thông báo cố định, không log exception/recipient/OTP và không làm response khác nhau. OTP đã commit vẫn giữ nguyên thời hạn/lượt thử; không tự reset ngân sách thử hoặc gửi lại liên tục khi lỗi vận chuyển. Email ghi giờ hết hạn theo Asia/Ho_Chi_Minh, UTC+7.

Đổi mật khẩu, đánh dấu OTP used và thu hồi refresh token cũ trong cùng transaction. **Giới hạn đã biết:** access JWT đã cấp vẫn có hiệu lực đến khi hết hạn theo cấu hình hiện hành; reset chỉ thu hồi refresh token, chưa vô hiệu ngay access token cũ. Task này không thay cơ chế JWT toàn hệ thống.

API không trả OTP/hash/password. Không ghi mã/email body vào log; DTO toString được che; lỗi SMTP/JSON/validation được trả bằng thông báo cố định, mail.debug=false. SMTP mail chỉ gửi code cho email account lấy từ DB.

## Đối chiếu AC

| AC | Bằng chứng |
|---|---|
| Đúng tài khoản; mã sai/hết hạn/đã dùng bị chặn | PasswordResetApiTest + PasswordResetPostgresTest: email ACTIVE, account khác, unknown/banned, counter, hết hạn đúng biên, used, lock đồng thời |
| Login mới được, cũ bị từ chối; không lộ dữ liệu | BCrypt + AuthService.login thật, revoke refresh; MockMvc kiểm SMTP lỗi vẫn 202 giống email không tồn tại; test giữ hash bị block mà request vẫn trả ngay, SMTP chỉ chạy sau commit; fixture SMTP thực kiểm giờ Việt Nam |
| TTL/lượt thử theo cấu hình | Mặc định 10m/5 được PM xác nhận; test override thành 60s/2; cấu hình thiếu/không hợp lệ không làm hỏng login |
| Luồng giao diện | 2 unit test API client anonymous/429 và browser test_connected_password_reset: thiếu cấu hình/retry, mã sai, mã đúng, xóa secret và login bằng mật khẩu mới |

## Chạy kiểm thử

```sh
mvn -B clean test
python -m unittest discover -s infra/azure/tests -v
python .github/scripts/test_validate_pr.py -v
cd frontend-web
npm test
npm run lint
npm run typecheck
npm run build
python tests/run_connected.py
```

Test PostgreSQL bật bằng RUN_NATIVE_POSTGRES_TESTS=true và AUTH_TEST_POSTGRES_URL trỏ DB kiểm thử riêng (mặc định auth_bootstrap_test). JPA create-drop trong test; không trỏ vào auth_db thực. CI đã có database riêng và cấu hình tương ứng. Browser fixture không thay thế Java/SMTP/PostgreSQL tests.

Nhánh theo yêu cầu: SE214-20. PR nhắm main độc lập SE214-22; đi kèm cùng quy tắc validator nhận nhánh Jira do PR22 chưa merge. Chờ TL review trước merge.
