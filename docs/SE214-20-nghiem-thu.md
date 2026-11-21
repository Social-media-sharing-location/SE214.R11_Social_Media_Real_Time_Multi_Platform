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

Tại màn hình đăng nhập, chọn “Quên mất rồi?”, nhập email, nhận mã, nhập OTP và mật khẩu mới. Giao diện hiển thị lỗi gửi/mã sai/quá lượt, giữ dữ liệu để thử lại, chặn gửi lặp trong lúc đang xử lý và xóa OTP/mật khẩu sau thành công. Form reset không kích hoạt form login bên ngoài. Không lưu OTP/mật khẩu mới trong browser storage.

- POST /api/auth/password-reset/request với {"email":"email-da-dang-ky"}: trả 202 với thông báo chung, chỉ gửi mail cho account ACTIVE tồn tại. Email khớp cách đăng ký/đăng nhập hiện hành, không tự đổi chữ hoa/thường riêng reset.
- POST /api/auth/password-reset/confirm với {"email":"email-da-dang-ky","otp":"ma-6-chu-so","newPassword":"mat-khau-moi"}: trả 200 khi đổi xong; 400 khi mã sai/hết hạn/đã dùng hoặc input không hợp lệ; 429 khi hết lượt thử.
- Hai route được mở công khai đúng đường dẫn tại Gateway; vẫn qua rate limiter auth hiện có.
- Mỗi tài khoản nhận tối đa một email trong một cửa sổ hiệu lực OTP. Xin lại trong thời gian này không cấp mã mới và không reset số lần sai. Sau khi mã hết hạn có thể xin lại.
- Mật khẩu mới khác mật khẩu cũ, ít nhất 8 ký tự và tối đa 72 byte UTF-8 phù hợp BCrypt; không tự đăng nhập sau reset.

## Lưu trữ và tính nhất quán

Bảng password_reset_otps được JPA quản lý theo cơ chế ddl-auto hiện có của auth-service; mỗi account một row, chỉ lưu hash BCrypt, expiresAt, failedAttempts và used. Khóa riêng row account bằng native FOR UPDATE trước khi đọc/ghi OTP. Hai confirm đồng thời chỉ một giao dịch thành công. Counter sai được commit qua exception OTP riêng; lỗi SMTP/DB/encoder vẫn rollback. Gửi SMTP trong transaction: gửi thất bại không để lại OTP khóa người dùng.

Đổi mật khẩu, đánh dấu OTP used và thu hồi refresh token cũ trong cùng transaction. Access JWT đã cấp vẫn theo hạn sống hiện hành; task này không thay cơ chế JWT toàn hệ thống.

API không trả OTP/hash/password. Không ghi mã/email body vào log; DTO toString được che; lỗi SMTP/JSON/validation được trả bằng thông báo cố định, mail.debug=false. SMTP mail chỉ gửi code cho email account lấy từ DB.

## Đối chiếu AC

| AC | Bằng chứng |
|---|---|
| Đúng tài khoản; mã sai/hết hạn/đã dùng bị chặn | PasswordResetApiTest + PasswordResetPostgresTest: email ACTIVE, account khác, unknown/banned, counter, hết hạn đúng biên, used, lock đồng thời |
| Login mới được, cũ bị từ chối; không lộ dữ liệu | BCrypt + AuthService.login thật trong test, revoke refresh; MockMvc kiểm response lỗi/thành công; SmtpOtpDeliveryTest gửi SMTP thực qua fixture nội bộ |
| TTL/lượt thử theo cấu hình | Mặc định 10m/5 được PM xác nhận; test override thành 60s/2; cấu hình thiếu/không hợp lệ không làm hỏng login |
| Luồng giao diện | 2 unit test API client anonymous/429 và browser test_connected_password_reset: lỗi gửi/retry, mã sai, mã đúng, xóa secret và login bằng mật khẩu mới |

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
