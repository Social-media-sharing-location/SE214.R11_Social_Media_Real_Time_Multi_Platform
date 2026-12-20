<h1 align="center">📍 VibeSocial</h1>

<p align="center">
  Mạng xã hội khám phá, chia sẻ và đánh giá địa điểm theo từng chi nhánh.<br>
  <strong>Đồ án SE214.R11</strong>
</p>

<p align="center">
  <a href="docs/SE214-53-kich-ban-demo.md">Kịch bản demo</a> ·
  <a href="NO_DOCKER_SETUP.md">Cài đặt</a> ·
  <a href="docs/sprint-0/PB-02_OpenAPI.json">OpenAPI</a> ·
  <a href="docs/sprint-0/PB-01_Kien_truc_D06.md">Kiến trúc</a> ·
  <a href="docs/sprint-0/PB-08_SRS_v1.4_Ban_sach.docx">SRS v1.4</a>
</p>

## Tính năng chính

| | Bạn có thể làm gì? |
| --- | --- |
| 🔎 **Khám phá** | Tìm theo tên hoặc địa chỉ, xem điểm tổng hợp, đọc đánh giá và mở chỉ đường. |
| 📌 **Đề xuất** | Gửi ảnh và ghim vị trí khi chưa có địa điểm. Bài viết đi kèm sẽ chờ quản trị viên duyệt. |
| ⭐ **Đánh giá** | Đăng `REVIEW` để chấm sao theo từng tiêu chí hoặc chọn `SHARE` để kể lại trải nghiệm. |
| 💬 **Kết nối** | Chia sẻ công khai hoặc với bạn bè, bình luận và nhắn tin theo thời gian thực. |

[Giao diện Next.js](frontend-web/) gọi các [dịch vụ Spring Boot](services/) qua API Gateway. [Post Service](services/post-service/) quản lý địa điểm, bài viết và đánh giá trong PostgreSQL. Kafka chuyển sự kiện đến bảng tin và thông báo.

## Chạy trên Windows

Cần **JDK 17**, **Maven**, **Node.js 24+** và thông tin kết nối môi trường demo của nhóm. Mở PowerShell tại thư mục gốc của repo.

**1. Chuẩn bị môi trường lần đầu**

```powershell
.\infra\no-docker\scripts\Setup.ps1
npm --prefix frontend-web ci
```

**2. Cấu hình kết nối**

Điền thông tin dịch vụ vào `.runtime/env.ps1` theo [hướng dẫn chạy local](NO_DOCKER_SETUP.md). Để dùng Google Maps, thêm API key và Map ID vào `frontend-web/.env.local` theo [hướng dẫn frontend](frontend-web/README.md). Giữ cả hai tệp này ngoài Git.

**3. Build và khởi động**

```powershell
.\infra\no-docker\scripts\Build.ps1
.\infra\no-docker\scripts\Start.ps1
```

Mở [VibeSocial](http://localhost:3000) hoặc [Swagger UI](http://localhost:8080/swagger-ui.html). Nếu đã đổi `GATEWAY_PORT`, dùng cổng mới cho Swagger UI.

Dừng ứng dụng bằng `.\infra\no-docker\scripts\Stop.ps1`.

<details>
<summary><strong>Kiểm thử và xử lý lỗi khởi động</strong></summary>

```powershell
mvn -B test
npm --prefix frontend-web run lint
npm --prefix frontend-web run typecheck
npm --prefix frontend-web run test:unit
npm --prefix frontend-web run build
```

Nếu ứng dụng chưa khởi động được, xem log trong `.runtime/logs`. Chạy lại `Doctor.ps1` để kiểm tra công cụ hoặc `Test-CloudConnections.ps1` để kiểm tra kết nối trong [thư mục script](infra/no-docker/scripts/).

[Xem quy trình CI](.github/workflows/ci-cd.yml) · [Ma trận kiểm thử hồi quy](docs/SE214-49-ma-tran-hoi-quy-he-thong.md)

</details>
