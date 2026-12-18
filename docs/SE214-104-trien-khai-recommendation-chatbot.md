# SE214-104 · Triển khai recommendation-service, chatbot-service và seed dữ liệu demo

Tài liệu dành cho DevOps (Minh, Tiến Sơn). Mục tiêu: đưa hai service Python lên VM Azure `doan1-backend`, rồi seed dữ liệu demo để kiểm thử các tính năng AI (SE214-80..86, 82..84, 99).

## 1. Thứ tự thực hiện

1. **Merge trước.** Workflow `Publish backend release` đóng gói từ `main`, nên mọi thay đổi phải nằm trên `main` trước khi deploy.
   - PR SE214-105: route gateway `PUT /api/places/{id}/outing-facts`.
   - PR SE214-104: script seed và tài liệu này.
   - Hai PR không đổi hành vi runtime hiện có, merge trước không ảnh hưởng production.
2. **Nâng agent trên VM để nhận runtime Python** theo mục 3, trước khi publisher tạo gói mixed-runtime. Bộ đóng gói nhận hai service Python cùng các module Spring Boot.
3. **Deploy** bản `main` mới: các service Java (gồm `api-gateway`, `post-service` migration `V10`, `notification-service` listener `OutingNotificationListener`) và hai service Python.
   - Nếu VM còn bản cũ dùng cổng `8096` cho `search-service`, cần phát hành đồng bộ backend mới để giải phóng cổng trước khi khởi động recommendation-service.
4. **Smoke** theo mục 5.
5. **Seed** theo mục 6. Seed cần backend đã chạy đủ, vì AI phân tích review trong lúc service hoạt động.

## 2. Hai service cần chạy

| Service | Cổng | Health | Phụ thuộc |
|---|---|---|---|
| `recommendation-service` | 8096 | `GET /actuator/health` | Postgres schema `sma_recommendation`, Kafka, Eureka, post-service, user-service, Gemini |
| `chatbot-service` | 8097 | `GET /actuator/health` | Redis/Valkey, Eureka, post-service, recommendation-service, user-service, Gemini |

- Python 3.12 (`requires-python >= 3.12`), mỗi service một venv: `python3.12 -m venv .venv && .venv/bin/pip install -r requirements.txt`.
- Lệnh chạy (thư mục làm việc là thư mục service): `.venv/bin/python -m uvicorn app.asgi:app --host 127.0.0.1 --port <cổng> --timeout-keep-alive 75`.
- Chạy bằng systemd với `Restart=on-failure`, giống các service Java. Chỉ nghe trên `127.0.0.1`, vì gateway gọi qua Eureka.
- Hai service tự đăng ký Eureka với tên `RECOMMENDATION-SERVICE` và `CHATBOT-SERVICE`. Gateway đã có route `/api/recommendations/**` và `/api/chatbot/**`. Caddy đã proxy `/api/**`, không cần sửa Caddy.
- recommendation-service tự chạy migration Alembic (`0001`→`0007`) khi khởi động.

## 3. Việc cần thêm vào pipeline

`package_backend.py` và `deploy_agent.py` hiện hỗ trợ hai service Python cùng 14 ứng dụng Java:

- Manifest `prebuilt-services-v2` khai báo runtime Python, cổng, môi trường và checksum `requirements.txt`; mã nguồn nằm trong `source.tar` từ Git. Python không cần JAR. Agent mới vẫn đọc được gói Java `prebuilt-jars-v1`.
- Venv Python 3.12 được tạo tại `/opt/doan/python-venvs/<service>/<checksum>`; chỉ tái sử dụng sau khi cài dependency thành công. Đổi requirements tạo môi trường mới, giữ môi trường cũ cho rollback.
- Unit dùng thư mục mã của chính bản phát hành, nghe `127.0.0.1`, nạp `native-redis.env`, chờ health `UP`. Hai service được ghi vào inventory khởi động và kiểm tra health/rollback cùng các service Java.
- Kafka trên VM: đảm bảo có topic `place-recommendation-events` và `outing-events` (danh sách đầy đủ ở `infra/no-docker/config/kafka/topics.txt`).

**Nâng agent trên VM trước khi phát hành gói v2.** Với repo private, xuất bốn file `infra/azure/install-auto-update.sh`, `infra/azure/deploy_agent.py`, `infra/no-docker/linux/start.sh`, `infra/no-docker/linux/wait-health.sh` từ đúng SHA đã review bằng `git archive`. Chuyển gói qua Azure RunShellScript/SSH quản trị, đối chiếu SHA-256 rồi giải nén giữ nguyên cấu trúc thư mục và chạy `bash infra/azure/install-auto-update.sh <storage-account-hiện-có>`. Script cài `python3.12-venv` và cập nhật agent; không cần chuyển token GitHub vào VM. Helper `apply-startup-fix.sh` tải URL raw chỉ dùng được khi VM truy cập được nguồn mã. Agent cũ sẽ từ chối gói v2 trước khi dừng các service đang chạy.

Giữ nguyên điều kiện phát hành: CI thành công cho đúng `main`, PR đã merge có approval hợp lệ và hai cờ CD đã được bật theo quy trình. Publish gói chưa đồng nghĩa VM đã triển khai thành công. Sau đó phải kiểm health hai cổng, Eureka và API như mục 5.

Owner-authorized exception for one synchronization release: set repository variable `AZURE_BACKEND_REVIEW_WAIVER_SHA` to the exact merged commit SHA. Only approval is waived for that SHA; successful CI, latest main, a merged PR and no outstanding `CHANGES_REQUESTED` remain mandatory. Gate evidence records the waiver without fabricating approval. Delete the variable after publication and VM verification to restore the default policy.

## 4. Biến môi trường

Tên biến là tên field viết hoa, không có prefix. Bí mật cấp qua `BACKEND_ENV_PS1` hoặc GitHub Environment secret, không ghi vào repo.

**recommendation-service**

| Biến | Giá trị |
|---|---|
| `CLOUD_POSTGRES_JDBC_URL` | JDBC Supabase có `currentSchema=sma_recommendation` |
| `CLOUD_POSTGRES_USERNAME`, `CLOUD_POSTGRES_PASSWORD` | role `sma_recommendation_service` (đã có trong `infra/no-docker/config/supabase/init-schemas.sql`) |
| `EUREKA_URI` | `http://127.0.0.1:8761/eureka/` |
| `EUREKA_INSTANCE_HOST` | `127.0.0.1` |
| `KAFKA_BOOTSTRAP_SERVERS` | `127.0.0.1:9092` |
| `GEMINI_API_KEY` | key production riêng (mục 7) |
| `RECOMMENDATION_RETRAIN_TOKEN` | tùy chọn; để trống thì tắt endpoint học lại nội bộ |

**chatbot-service**

| Biến | Giá trị |
|---|---|
| `EUREKA_URI`, `EUREKA_INSTANCE_HOST` | như trên |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | Valkey loopback của VM |
| `GEMINI_API_KEY` | cùng key production |
| `CHATBOT_DAILY_TOKEN_BUDGET` | mặc định 150000 token/người/ngày, chặn chi phí |

`OPENAI_API_KEY` không bắt buộc. Đây là provider dự phòng, hiện chưa có key.

## 5. Smoke sau deploy

1. `curl http://127.0.0.1:8096/actuator/health` và `:8097` trả `200`. Eureka liệt kê hai service ở trạng thái `UP`.
2. Qua domain production, đăng nhập rồi mở `/for-you` (Khám phá cho bạn), `/assistant` (Trợ lý AI), `/outings` (Chọn quán cùng bạn). Không trang nào báo "AI chưa được cấu hình".
3. Bằng token Admin, `PUT /api/places/{id}/outing-facts` trả `200` (xác nhận route SE214-105).

## 6. Seed dữ liệu demo

Script chỉ gọi API công khai qua gateway: không đụng database, không gọi `/internal`. Chạy lại an toàn: dữ liệu đã có được báo `existed`.

```powershell
$env:SEED_ADMIN_EMAIL = '<tài khoản Admin có sẵn>'
$env:SEED_ADMIN_PASSWORD = '<mật khẩu Admin>'
$env:SEED_USER_PASSWORD = '<mật khẩu chung cho 6 user demo>'
python infra/azure/seed_demo.py --base-url https://<backend-host> --dry-run
python infra/azure/seed_demo.py --base-url https://<backend-host>
```

- Kết quả mong đợi ở lần đầu: 6 user, 14 quán (đề xuất → Admin duyệt → giá, khu vực, outing-facts), 25 review, 5 cặp bạn. Exit code `0`.
- Tài khoản Admin phải có sẵn, script không tạo Admin.
- Chỉ dùng tài khoản demo `@example.test`, không đưa dữ liệu người dùng thật.
- AI phân tích review khi từng user demo mở "Gu của bạn"/"Khám phá cho bạn" lần đầu (hoặc khi có sự kiện Kafka). Mở trang của 6 user một lượt trước buổi demo.

## 7. Gemini API key

- Tạo key riêng cho production trong Google AI Studio, tách khỏi key phát triển, và đặt giới hạn quota/ngân sách.
- Key nằm trong secret `BACKEND_ENV_PS1` của environment `staging`: thêm dòng `GEMINI_API_KEY = '<key>'` vào hashtable `$CloudEnvironment`. GitHub không cho đọc lại secret, nên người giữ bản đầy đủ của file sửa và lưu lại. `package_backend.py` nạp key này vào cả recommendation-service và chatbot-service.
- Gửi key cho người cập nhật secret qua link xem một lần (ví dụ onetimesecret.com) hoặc trình quản lý mật khẩu của nhóm. Không gửi key qua group chat, comment GitHub hay Jira.
- Key gói miễn phí cho phép Google dùng nội dung gửi lên để cải thiện sản phẩm. Review người dùng thật đi qua đó, nên production nên dùng key có bật billing (liên quan NFR-10).

### Đổi secret cần một commit mới

Mỗi commit trên `main` chỉ có **một gói phát hành bất biến** (`packages/<sha>.tar.gz`). Bí mật được đóng vào gói lúc publish, nên sau khi sửa `BACKEND_ENV_PS1`, chạy lại publish cho commit cũ sẽ dừng với `Immutable package checksum differs`. Đây là cơ chế chống thay nội dung một bản đã phát hành, không phải lỗi.

Để VM nhận secret mới, merge một PR có approval vào `main`. Publish chạy cho commit mới và đóng gói với secret hiện tại. Không dùng waiver cho trường hợp này, vì waiver không vượt được kiểm tra gói bất biến.

## 8. Kết quả kiểm thử trên stack local (15/12/2026)

Chạy toàn bộ backend từ `main` mới nhất cùng route SE214-105 và Gemini thật, DB trống, sau đó seed bằng script này.

| Tính năng | Kết quả |
|---|---|
| SE214-80 Gu của bạn | 6/6 user được phân tích đủ review, top khía cạnh khác nhau theo user, có trích dẫn; "Không đúng" ẩn rồi khôi phục được |
| SE214-81 Khám phá cho bạn | Danh sách khác nhau theo user, lý do có dẫn chứng, loại quán đã review; dismiss, lưu quán, ghi sự kiện chạy đúng |
| SE214-86 Học lại | CLI chạy, không kích hoạt mô hình vì dữ liệu dưới ngưỡng 200 mẫu (đúng thiết kế) |
| SE214-85 Gợi ý chủ động | Quán café yên tĩnh mới + 2 review: Minh nhận thông báo, Hùng không nhận |
| SE214-84 Trợ lý viết review | Gợi ý Yên tĩnh 1★, Đồ uống 5★ từ "quán ồn nhưng cà phê ngon"; cảnh báo lộ nơi làm việc và lịch sinh hoạt cho bài FRIENDS; nút "AI gợi ý" trên form hoạt động |
| SE214-99 Đi chơi nhóm | Mời → tham gia → mở vòng (3 quán, có % phù hợp, lý do, đánh đổi) → bình chọn → chốt → thông báo cho từng thành viên |
| SE214-82 Chatbot | Tìm quán, so sánh, gợi ý cá nhân; câu trả lời dẫn tới quán thật; không bịa quán không có |
| SE214-83 Lịch trình | 3 điểm dừng kèm quãng đường và link Google Maps; thiếu thông tin thì hỏi lại |
| Bảo vệ riêng tư | Người lạ hỏi tác giả review FRIENDS bị từ chối; prompt injection bị từ chối |

Hạn chế đã biết, không chặn deploy:

- Trang feed gọi nhiều request song song nên có thể gặp `429` với giới hạn mặc định của gateway (cần xử lý ở ticket riêng).
- Trích dẫn in nghiêng dùng font Georgia hiển thị chưa trọn chữ Việt có hai dấu (ví dụ "tốt").
