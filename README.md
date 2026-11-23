<h1 align="center">📍 SE214 — Mạng xã hội khám phá, chia sẻ và đánh giá địa điểm</h1>

<p align="center">
  <a href="docs/sprint-0/PB-08_SRS_v1.4_Ban_sach.docx"><img alt="Đồ án SE214 · SRS v1.4" src="https://img.shields.io/badge/SE214-SRS_v1.4-4338CA?style=for-the-badge"></a>
  <a href="frontend-web/README.md"><img alt="Giao diện Next.js" src="https://img.shields.io/badge/Web-Next.js-0F766E?style=for-the-badge"></a>
  <a href="pom.xml"><img alt="Backend Spring Boot" src="https://img.shields.io/badge/API-Spring_Boot-166534?style=for-the-badge"></a>
  <a href="docs/sprint-0/PB-02_OpenAPI.json"><img alt="Hợp đồng OpenAPI PB-02" src="https://img.shields.io/badge/OpenAPI-PB--02-B45309?style=for-the-badge"></a>
</p>

<p align="center">
  <a href="#phạm-vi-đồ-án">Tính năng</a> ·
  <a href="#trạng-thái-demo">Demo</a> ·
  <a href="#chạy-thử-trên-windows">Cài đặt</a> ·
  <a href="#kiểm-thử">Kiểm thử</a> ·
  <a href="#kiến-trúc-và-tài-liệu">Tài liệu</a>
</p>

SE214 giúp người dùng tìm địa điểm (Place), chia sẻ trải nghiệm và đọc đánh giá gắn với từng chi nhánh. Người dùng có thể đăng **SHARE** để chia sẻ hoặc **REVIEW** để chấm sao và đánh giá theo thuộc tính. Trang Place tập hợp thông tin địa điểm, bài đánh giá và điểm tổng hợp theo quy tắc của đề tài.

## Phạm vi đồ án

- **Tìm và đề xuất địa điểm.** Tìm theo tên hoặc địa chỉ trên dữ liệu SE214. Khi chưa có Place phù hợp, người dùng gửi đề xuất có ảnh và ghim vị trí. Admin duyệt hoặc từ chối đề xuất. Bài gắn với đề xuất ở trạng thái chờ cho đến khi có quyết định.
- **Chia sẻ và đánh giá.** SHARE và REVIEW gắn với một Place hoặc đề xuất. Người dùng chọn Công khai hoặc Bạn bè. Phạm vi MVP gồm chấm điểm cộng đồng, tổng hợp điểm Place và hiển thị REVIEW theo quyền xem.
- **Trang Place và bản đồ.** Google Maps hỗ trợ chọn ghim, hiển thị tọa độ đã lưu và mở chỉ đường. Tên, địa chỉ, bài đánh giá và kết quả tìm kiếm lấy từ dữ liệu SE214.
- **Tương tác xã hội.** Feed, kết bạn, theo dõi, Block, bình luận, reaction, thông báo, chat và Fanpage hỗ trợ các luồng chia sẻ và tương tác quanh địa điểm.

### Luồng địa điểm và bài viết

Luồng dưới đây mô tả nghiệp vụ SE214. Xem bảng trạng thái demo để chọn phần có thể thử trên `main`.

```mermaid
flowchart TD
    Search["🔎 Tìm Place theo tên hoặc địa chỉ"] --> Found{"Đã có Place?"}
    Found -->|Có| Write["Đăng SHARE hoặc REVIEW"]
    Found -->|Chưa| Propose["Gửi đề xuất có ảnh và ghim"]
    Propose --> Pending["Bài gắn đề xuất chờ Admin duyệt"]
    Pending -->|Duyệt và bài hợp lệ| Place["📍 Place hiển thị bài đã xuất bản theo quyền xem"]
    Pending -->|Từ chối hoặc bài vi phạm cooldown| Discard["Loại bài chờ và thông báo tác giả"]
    Write --> Place
    classDef discover fill:#E0E7FF,stroke:#4338CA,color:#1E1B4B
    classDef pending fill:#FEF3C7,stroke:#B45309,color:#451A03
    classDef published fill:#CCFBF1,stroke:#0F766E,color:#042F2E
    classDef discarded fill:#FFE4E6,stroke:#BE123C,color:#4C0519
    class Search,Found discover
    class Propose,Pending pending
    class Write,Place published
    class Discard discarded
```

## Trạng thái demo

| Luồng | Trạng thái trên `main` |
| --- | --- |
| Tìm Place theo tên hoặc địa chỉ | Gọi `GET /api/places?q=...` qua Gateway. Phần tìm Place hiện có ở API. |
| Đề xuất Place và xử lý bài chờ | Backend có API tạo đề xuất, tạo bài chờ và duyệt hoặc từ chối. Các trang preview đề xuất dùng dữ liệu mẫu và mặc định tắt. |
| Trang chi tiết Place | Đã có trang `/places/{id}`. Để thử ghim và chỉ đường, cấu hình Maps theo hướng dẫn frontend. Ca hiển thị REVIEW thật khi Maps lỗi đang chờ nghiệm thu. |
| Form SHARE/REVIEW và chấm điểm cộng đồng | API tạo bài gắn Place đã có. Form chuyên biệt và API chấm điểm cộng đồng đang được tích hợp. |

Xem bằng chứng cho [tìm Place](docs/SE214-35-nghiem-thu.md), [xử lý bài chờ](docs/SE214-25-nghiem-thu.md) và [nghiệm thu trang Place](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/34).

## Công nghệ

| Thành phần | Công nghệ đang dùng |
| --- | --- |
| Frontend | Next.js 16, React 19, TypeScript. Môi trường Node.js 24+. |
| Backend | Java 17, Spring Boot 3.3.4, Spring Cloud 2023.0.3. Build bằng Maven. |
| Dữ liệu và sự kiện | PostgreSQL và Flyway cho `post-service`, Kafka cho các sự kiện nghiệp vụ. MongoDB, Redis/Valkey và lưu trữ đối tượng phục vụ các module liên quan. |
| Kiểm thử | JUnit và Maven cho backend, `node --test` cho unit test frontend. GitHub Actions chạy kiểm tra frontend/backend. |

Xem phiên bản đầy đủ trong [Maven POM](pom.xml) và [package.json của frontend](frontend-web/package.json).

### Cấu trúc repo

```text
.
├── frontend-web/        # Giao diện Next.js
├── services/            # Các service nghiệp vụ Spring Boot
│   └── post-service/   # Place, đề xuất, SHARE và REVIEW
├── infra/               # Gateway, Eureka, Config Server và script chạy thử
├── common/              # Thư viện Java dùng chung
├── config-repo/         # Cấu hình chung cho backend
├── docs/                # SRS, hợp đồng API và hồ sơ nghiệm thu
└── .github/workflows/   # CI/CD
```

## Chạy thử trên Windows

**1. Clone và kiểm tra công cụ**

```powershell
git clone https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform.git
Set-Location SE214.R11_Social_Media_Real_Time_Multi_Platform
java -version
mvn -version
node -v
```

**2. Chuẩn bị cấu hình demo**

```powershell
.\infra\no-docker\scripts\Setup.ps1
```

| Cấu hình | Dùng để |
| --- | --- |
| `.runtime/env.ps1` | Khai báo kết nối dữ liệu và cổng `GATEWAY_PORT`. Dùng thông tin môi trường demo của nhóm theo [hướng dẫn chạy local](NO_DOCKER_SETUP.md). |
| `frontend-web/.env.local` | Nếu demo bản đồ, cấu hình API key và map ID từ [mẫu cấu hình](frontend-web/.env.example) theo [hướng dẫn frontend](frontend-web/README.md). |

**3. Build, kiểm tra và mở ứng dụng**

```powershell
Push-Location frontend-web
npm ci
Pop-Location
.\infra\no-docker\scripts\Build.ps1
.\infra\no-docker\scripts\Doctor.ps1
.\infra\no-docker\scripts\Start.ps1
```

Mở [giao diện web](http://localhost:3000) hoặc [Swagger UI qua Gateway](http://localhost:8080/swagger-ui.html). Nếu đã đổi `GATEWAY_PORT`, dùng cổng đó cho các lệnh API. Dừng bằng `.\infra\no-docker\scripts\Stop.ps1`.

### Test nhanh API

<details>

<summary>Đăng SHARE công khai cho một Place có sẵn</summary>

Tìm một Place có sẵn theo tên hoặc địa chỉ để lấy ID. Sau đó đăng một SHARE công khai bằng tài khoản demo đã kích hoạt. Đăng ký qua API cần trường `phone`.

```powershell
$api = 'http://localhost:8080'
$query = [uri]::EscapeDataString((Read-Host 'Tên hoặc địa chỉ Place'))
$places = Invoke-RestMethod "$api/api/places?q=$query"
$places.data.content | Format-Table id, name, address

$placeId = Read-Host 'ID của Place đang mở trong danh sách'
$account = Get-Credential -Message 'Nhập email và mật khẩu tài khoản demo'
$loginBody = @{
    email = $account.UserName
    password = $account.GetNetworkCredential().Password
} | ConvertTo-Json
$login = Invoke-RestMethod "$api/api/auth/login" -Method Post `
    -ContentType 'application/json' -Body $loginBody
$headers = @{
    Authorization = "Bearer $($login.data.accessToken)"
    'Idempotency-Key' = [guid]::NewGuid().ToString()
}
$postBody = @{
    postType = 'SHARE'
    placeId = $placeId
    visibility = 'PUBLIC'
    content = 'Địa điểm có chỗ ngồi phù hợp để học nhóm.'
} | ConvertTo-Json
Invoke-RestMethod "$api/api/posts" -Method Post -Headers $headers `
    -ContentType 'application/json' -Body $postBody
```

Để thử REVIEW hoặc bài chờ duyệt, dùng các payload mẫu của `POST /api/posts` và `POST /api/place-proposals` trong [OpenAPI PB-02](docs/sprint-0/PB-02_OpenAPI.json).

</details>

## Kiểm thử

Từ thư mục gốc, chạy Maven để kiểm tra backend. Với frontend đã chạy `npm ci`, dùng các lệnh tương ứng trong workflow:

```powershell
mvn -B test

Push-Location frontend-web
npm run lint
npm run typecheck
npm run test:unit
npm run build
Pop-Location
```

CI chạy `mvn -B clean install` và khởi tạo PostgreSQL cho các ca migration. Khi cần đối chiếu ca có DB, xem cấu hình và log của [workflow CI](.github/workflows/ci-cd.yml).

### Khi chạy thử gặp lỗi

| Hiện tượng | Kiểm tra |
| --- | --- |
| Gateway chưa lên hoặc web báo lỗi kết nối | Chạy `Doctor.ps1`, xem `.runtime/logs` và đối chiếu `GATEWAY_PORT` trong `.runtime/env.ps1`. |
| Backend báo lỗi kết nối kho dữ liệu | Kiểm tra cấu hình môi trường demo, rồi chạy `Test-CloudConnections.ps1` trong `infra/no-docker/scripts/`. |
| Trang Place tải được nhưng bản đồ không hiện | Kiểm tra API key, map ID và origin được phép theo [hướng dẫn frontend](frontend-web/README.md). Khởi động lại frontend sau khi đổi cấu hình. |

## Kiến trúc và tài liệu

Next.js gọi API Gateway. Backend Spring Boot gồm **11 service nghiệp vụ và 3 ứng dụng hạ tầng**. `post-service` xử lý Place, đề xuất địa điểm, SHARE/REVIEW và dữ liệu đánh giá theo kiến trúc D-06. PostgreSQL lưu dữ liệu nghiệp vụ của `post-service`, còn Kafka chuyển sự kiện đến các service như Feed và Notification.

- [SRS v1.4](docs/sprint-0/PB-08_SRS_v1.4_Ban_sach.docx) và [quyết định kiến trúc D-06](docs/sprint-0/PB-01_Kien_truc_D06.md).
- [Hợp đồng API PB-02](docs/sprint-0/PB-02_OpenAPI.json) và [cấu hình Maven](pom.xml).
- [CI/CD](.github/workflows) chạy kiểm tra Next.js và các module Maven của backend.
