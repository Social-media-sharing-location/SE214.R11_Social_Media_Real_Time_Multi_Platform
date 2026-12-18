# UI web Next.js — đã nối backend Java native

Giữ UI Next.js/React/TypeScript của Thiên Sơn (BoyinGlasses), dùng backend Java/Kafka/cloud stores hiện có, **không Docker**. Đã thay tài khoản và dữ liệu demo trong luồng nghiệp vụ bằng API/JWT thật. Ảnh artwork trên trang đăng nhập vẫn là asset giao diện.

## Chạy ở máy hiện tại

Cần Node24 và npm. Backend native phải đang hoạt động; gateway trong `.runtime/env.ps1` của máy kiểm tra là **18080**, khác mặc định8080 của template.

```powershell
cd frontend-web
npm ci --no-audit --no-fund
$env:GATEWAY_UPSTREAM = 'http://127.0.0.1:18080'
npm run dev
```

Mở `http://127.0.0.1:3000`. Sao chép `.env.example` thành `.env.local` và đặt cổng gateway thực nếu muốn giữ cấu hình local. File `.env.local` không đưa vào Git. `npm run dev` và `npm run build` dùng Webpack để thống nhất đường chạy đã kiểm tra trên Windows.

Backend phải cho phép đúng origin UI trong `CORS_ALLOWED_ORIGINS` ở gateway/chat/notification. Launcher local mở UI tại `http://localhost:3000`; cấu hình CORS phải cho phép origin đó. Không mở wildcard.

Production native:

```powershell
$env:GATEWAY_UPSTREAM = 'http://127.0.0.1:18080'
npm run build
npm run start
```

Gateway được ghi vào rewrites lúc build; thay URL cần build lại. Không phát hành `.next` đã build cho fixture3399. Backend cần chạy riêng; Next không tự bật Azure VM hoặc khởi động các Java service.

## Cấu hình

| Biến | Ý nghĩa |
|---|---|
| `GATEWAY_UPSTREAM` | URL gateway cho Next proxy `/api/*`, `/ws/*`, `/ws-notifications/*`; mặc định 8080, máy kiểm tra 18080 |
| `NEXT_PUBLIC_API_BASE_URL` | Để trống để dùng cùng origin; chỉ đặt khi API có public origin riêng |
| `NEXT_PUBLIC_WS_BASE_URL` | Để trống để dùng cùng origin; public origin HTTP(S)/WS(S) riêng nếu cần |
| `NEXT_PUBLIC_GOOGLE_MAPS_API_KEY` | Browser API key Google Maps (tùy chọn); khi trống, 3 bản đồ tự động fallback sang Leaflet/OpenStreetMap |
| `NEXT_PUBLIC_GOOGLE_MAPS_MAP_ID` | JavaScript Map ID cho Advanced Markers (mặc định `DEMO_MAP_ID` khi thử nghiệm) |

Các biến public chứa cấu hình trình duyệt (URL, Maps key có giới hạn và map ID), không chứa DB password, token hoặc credential cloud. Session nằm trong sessionStorage theo tab; dữ liệu nghiệp vụ lấy từ server. Tùy chọn/bản nháp lưu local theo account ID; file đang chọn chỉ ở bộ nhớ, không coi blob URL là media đã upload.

## Bản đồ Google Maps, Places Autocomplete & Fallback không cần key

Đặt `NEXT_PUBLIC_GOOGLE_MAPS_API_KEY` (và `NEXT_PUBLIC_GOOGLE_MAPS_MAP_ID`) trong `.env.local` trước khi chạy dev/build, hoặc cấu hình GitHub Secret/Variable tương ứng cho job `cloudflare-workers-production`. Trong Google Cloud Console:
- Bật billing và kích hoạt đủ 3 API: **Maps JavaScript API**, **Places API** (cho gợi ý địa chỉ) và **Geocoding API** (cho tìm địa chỉ lên bản đồ & reverse-geocode khi kéo ghim).
- Giới hạn key theo **Websites (HTTP referrers)** với đúng origin UI local/production (ví dụ `http://localhost:3000/*` và domain HTTPS của nhóm) và giới hạn API restrictions đúng 3 API trên. Key public xuất hiện trong bundle/request trình duyệt; không dùng key server hoặc key không giới hạn. Thay cấu hình `NEXT_PUBLIC_*` cần khởi động lại dev hoặc build lại.

Cơ chế fallback an toàn:
- **Khi chưa cấu hình `NEXT_PUBLIC_GOOGLE_MAPS_API_KEY` (key trống):** cả 3 component (`PlaceMap`, `MiniSpotsMap`, `ProposalLocationPicker`) tự động chuyển sang **Leaflet + OpenStreetMap** (`data-map-provider="leaflet"`) thay vì báo lỗi thiếu key, giúp bản demo production không bao giờ bị vỡ bản đồ trước khi gắn key Google Maps.
- **Khi `NEXT_PUBLIC_GOOGLE_MAPS_API_KEY` đã cấu hình:** kích hoạt đầy đủ Google Maps Advanced Markers (`NEXT_PUBLIC_GOOGLE_MAPS_MAP_ID`), Places Autocomplete, Geocoding và reverse-geocoding mà không xin GPS (`navigator.geolocation`).
- **Khi Geocoder trả về `unavailable`** (chưa bật Geocoding API, hạn mức hoặc đang chạy Leaflet fallback): form đề xuất địa điểm vẫn cho phép gửi địa chỉ đường hợp lệ theo hình thức nhập tay (chỉ chặn khi Geocoder xác nhận `zero_results` hoặc địa chỉ không hợp lệ).

Dùng `ProposalLocationPicker` từ `src/components/proposal-location-picker.tsx` bên trong Client Component, truyền `value: { latitude: number; longitude: number } | null` và `onChange(point)` để cập nhật state của caller ngay khi click/thả ghim. Mount để mở, unmount để đóng và gỡ listener. Tâm ban đầu và thao tác dịch bản đồ không chọn vị trí; nút **Place pin at map center** cho phép chọn ghim đầu bằng bàn phím. Khi bản đồ lỗi, thông báo được đọc qua alert, có nút thử lại và giá trị caller đã chọn vẫn giữ nguyên.

Script và bước khởi tạo thư viện đều có giới hạn 15 giây; lỗi mạng/import tạm thời có thể thử lại, giữ giá trị caller đã chọn. Khi caller không chấp nhận `onChange`, ghim vẫn theo `value` đã commit. Nút thử lại đưa focus về thông báo ổn định. Lỗi xác thực của SDK đã chạy không được sửa bằng nạp script lần nữa: kiểm tra key/billing/referrer/API restrictions, lưu bản nháp địa chỉ/ảnh/ghim rồi tự tải lại trang sau khi sửa cấu hình. Picker không tự tải lại hoặc điều hướng và không hứa khôi phục xác thực ngay trong trang.

Unit tests dùng SDK giả kích hoạt listener thực của picker và kiểm cả component; không cần key hoặc mạng Google. SDK thật và thao tác bàn phím/trình đọc màn hình trên trình duyệt cần kiểm tra riêng ở môi trường tích hợp.

## Các luồng đã nối

- Auth register/login/restore/refresh/logout; profile, tìm người, friend requests, follow.
- Feed, post detail/CRUD, ảnh/video multipart, bình luận/reply/edit/delete, reaction, saved và report.
- Chat theo conversation ID qua native WebSocket/STOMP; đợi server echo, chống trùng message ID, read state và reconnect; share post bằng URL nội bộ có thể bấm.
- Notification IDs/read từ server.
- Stories và Explore (thảo luận theo Group) đã gỡ khỏi UI vì nằm ngoài phạm vi P0 của SE214.

Location của composer chỉ là bản nháp vì backend Post chưa có trường đó. Theme, popup preference và draft là tùy chọn trình duyệt. Danh sách following hiển thị các tài khoản đã tải và kiểm tra trạng thái, vì backend chưa có endpoint list-following. Đây không phải nguồn dữ liệu giả thay thế backend.

Upload POST nhận MIME image/video theo backend; tệp dưới50MiB có chừa overhead multipart. Document/audio chỉ thuộc hợp đồng CHAT. Avatar/media từ backend dùng URL thật, không ghép URL HTTPS vào `/assets/`.

## Kiểm tra

```powershell
npm test
npm run lint
npm run typecheck
```

Browser regression dùng HTTP/STOMP fixture có trạng thái:

```powershell
$env:GATEWAY_UPSTREAM = 'http://127.0.0.1:3399'
$env:NEXT_PUBLIC_API_BASE_URL = ''
$env:NEXT_PUBLIC_WS_BASE_URL = ''
npm run build
npm run test:connected
```

Cần Chrome và Python `websockets`. Runner tự tạo profile Chrome tạm, khởi động/tắt fixture+Next của chính nó. Fixture không phải Java backend thật. Sau kiểm tra, build lại cho gateway thật18080 trước khi dùng production. `npm run test:legacy-demo` giữ bộ kiểm tra lịch sử của bản demo local; không phải bộ nghiệm thu backend hiện hành.

## Vận hành và triển khai

- [Runtime Node không Docker](../infra/no-docker/nextjs/README.md)
- [Hướng dẫn kiểm thử UI đã nối backend](tests/README.md)

CI production phát hành UI Next.js lên Cloudflare Workers sau khi backend và UI checks trên `main` đều qua. GitHub cần biến `AZURE_BACKEND_HOST`, `CLOUDFLARE_ACCOUNT_ID` và secret `CLOUDFLARE_API_TOKEN` có quyền Workers Scripts Edit. URL `workers.dev` xuất hiện trong job deploy.
