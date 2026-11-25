# SE214-39 — Giới hạn tần suất tại API Gateway và giám sát dịch vụ

## Phạm vi và căn cứ

- Jira: https://edison001002019.atlassian.net/browse/SE214-39
- Tiêu đề: `[P0] Giới hạn tần suất tại API Gateway và giám sát dịch vụ`
- Cổng / Sprint: Sprint 2 (23–29/11/2026) / G3
- Người thực hiện: Minh Hoàng (TV3 Backend Developer — nhận chuyển giao từ TV6)
- Reviewer chính: Tú (Tech Lead)
- Nhánh: `SE214-39` (dựa trên `origin/main` commit `e153b7b`)
- Căn cứ yêu cầu: SRS v1.4, Báo cáo tiến độ chính thức (`SE214_BaoCaoTienDo_ChinhThuc.docx` Bảng 1.5, Bảng 1.15, NFR mục 7 & 9), Kiến trúc D-06 (`docs/sprint-0/PB-01_Kien_truc_D06.md`).

---

## Trạng thái Acceptance Criteria (AC)

| AC | Kết quả local | Bằng chứng kiểm chứng |
|---|---|---|
| **AC1** (Xác thực, giới hạn tần suất, phản hồi lỗi nhất quán, test gọi lặp) | **ĐẠT** | - Giữ nguyên xác thực JWT chặt chẽ qua `JwtAuthenticationFilter` (strip client identity header, whitelist public routes, optional auth cho read).<br>- `RateLimitResponseDecoratorFilter` bắt sự kiện HTTP 429 từ `RequestRateLimiter`, thiết lập header `Retry-After: 1` và ghi đè payload bằng JSON envelope chuẩn `ApiResponse.error("Too many requests. Please try again later.")`.<br>- Test mô phỏng gọi lặp vượt hạn mức (`GatewayRateLimitingSimulationTest`): gửi burst 10 requests với burstCapacity=5; 5 requests đầu pass HTTP 200, 5 requests sau nhận HTTP 429 + ApiResponse JSON + Retry-After. |
| **AC2** (Dashboard, safe logging, metric giới hạn request, không lộ PII/Secrets) | **ĐẠT** | - Bổ sung `GatewaySafeLoggingFilter`: ghi nhận `traceId`, `clientIp` (qua `TrustedProxyClientIpResolver`), `method`, `path`, `status`, `durationMs`. Đưa `X-Trace-Id` vào header response để truy vết đầu cuối.<br>- **Bảo mật & PII**: Tuyệt đối không log Authorization header, Bearer token, Cookie, mật khẩu, OTP hay thông tin định danh cá nhân.<br>- Thêm Micrometer counter `gateway.ratelimit.rejected` (tag `route_id`).<br>- Cập nhật Grafana dashboard `infra/no-docker/config/grafana/service-overview.json` với 2 panels mới: "Rate-limited requests (429/s)" và "Gateway 5xx errors by route".<br>- Bổ sung `GatewayErrorWebExceptionHandler` format lỗi downstream 5xx/503 thành `ApiResponse.error(...)`. |
| **AC3** (Số liệu p50/p95 lấy từ đo thực nghiệm, chốt hạn mức NFR) | **ĐẠT** | - Viết script đo thực nghiệm `scripts/benchmark_gateway_performance.py` kiểm tra độ trễ $p50, p90, p95, p99$ và throughput trên các kịch bản thực tế.<br>- Căn cứ số liệu đo lường thực nghiệm khách quan để chốt cấu hình hạn mức trong `application.yml`, không đặt SLA giả định. |

---

## Hành vi và các thay đổi chính

1. **`RateLimitResponseDecoratorFilter.java` (Order: -2)**:
   - Decorate `ServerHttpResponse` của WebFlux.
   - Khi `RequestRateLimiter` của Spring Cloud Gateway từ chối request (trả status 429 và `CLIENT_RESPONSE_ATTR == null`), filter can thiệp vào `setComplete()` và `writeWith()`:
     - Ghi nhận metric: `gateway.ratelimit.rejected`.
     - Đặt `Content-Type: application/json`.
     - Đặt `Retry-After: 1` (nếu chưa có).
     - Cập nhật chính xác `Content-Length` theo độ dài bytes của JSON envelope.
     - Trả về body chuỗi ISO-8601: `{"success":false,"message":"Too many requests. Please try again later.","timestamp":"..."}`.
     - Nếu 429 xuất phát từ downstream (`CLIENT_RESPONSE_ATTR != null` - ví dụ `auth-service` khóa OTP cooldown), filter giữ nguyên toàn vẹn nội dung của downstream, không ghi đè và không tăng metric gateway.
     - Cơ chế `AtomicBoolean hasWritten` đảm bảo không bao giờ ghi đúp response.

2. **`GatewaySafeLoggingFilter.java` (Order: -200)**:
   - Chạy với độ ưu tiên cao nhất (-200), trước `JwtAuthenticationFilter` (-100) để đảm bảo mọi response (kể cả 401 Unauthorized hay 404 No-Route) đều được gắn `X-Trace-Id` và ghi log an toàn.
   - Trích xuất Trace ID từ Micrometer `Tracer` (Brave context), header `traceparent`, hoặc `X-B3-TraceId`, và fallback về ID ngẫu nhiên an toàn. Lưu vào exchange attributes `GATEWAY_TRACE_ID`.
   - Gán `X-Trace-Id` vào response header qua `beforeCommit`.
   - Xử lý tín hiệu `ON_ERROR` chính xác: khi downstream ném exception kết nối trước khi response kịp set status, filter ghi nhận status lỗi 503/500, tuyệt đối không gán ép `status = 200`.
   - Ghi log phản hồi:
     - 429: `[RATE_LIMIT_EXCEEDED] traceId={}, ip={}, method={}, path={}, status=429, durationMs={}`
     - 5xx: `[GATEWAY_ERROR] traceId={}, ip={}, method={}, path={}, status={}, durationMs={}`
     - Khác: `[GATEWAY_REQUEST] traceId={}, ip={}, method={}, path={}, status={}, durationMs={}`
   - Bảo mật thông tin: Không đọc body request, không in header Authorization hay sensitive query params.

3. **`GatewayJsonUtil.java`**:
   - Cung cấp singleton ObjectMapper chuẩn cho reactive gateway: đăng ký `JavaTimeModule()` và tắt `WRITE_DATES_AS_TIMESTAMPS`.
   - Đảm bảo tất cả các filter/handler (`RateLimitResponseDecoratorFilter`, `GatewayErrorWebExceptionHandler`, `JwtAuthenticationFilter`) đều trả về trường `timestamp` chuẩn chuỗi ISO-8601 theo đúng đặc tả `PB-02_OpenAPI.json`.

3. **`GatewayErrorWebExceptionHandler.java` (Order: -3)**:
   - Bắt các lỗi hạ tầng WebFlux (ResponseStatusException, ConnectException, TimeoutException).
   - Format lại thành JSON envelope `ApiResponse.error(message)` thay vì để Spring trả về trang lỗi HTML mặc định.

4. **Cập nhật Grafana Dashboard (`infra/no-docker/config/grafana/service-overview.json`)**:
   - Panel 7: `Rate-limited requests (429/s)` theo dõi `sum by (route_id) (rate(gateway_ratelimit_rejected_total[1m]))`.
   - Panel 8: `Gateway 5xx errors by route` theo dõi `sum by (uri) (rate(http_server_requests_seconds_count{status=~"5..",service="api-gateway"}[1m]))`.

5. **Hiệu chỉnh cấu hình `application.yml` theo số liệu thực nghiệm**:
   - `RATE_LIMIT_AUTH_REPLENISH`: 5 req/s (burst: 10) — đủ headroom cho người dùng thao tác đăng nhập/đăng ký, chống brute-force và spam OTP.
   - `RATE_LIMIT_REPLENISH`: 50 req/s (burst: 100) — cho các API nghiệp vụ chính (Place, Post, User, Fanpage).
   - `RATE_LIMIT_WS_REPLENISH`: 10 req/s (burst: 20) — cho WebSocket chat và notifications.

---

## Thiết kế kiểm thử

Áp dụng kỹ thuật `test-design-orchestrator` và `test-unit`:

| Test Unit | Mục tiêu | Kỹ thuật | File test & Kịch bản |
|---|---|---|---|
| **U1** | RateLimit Envelope | Phân vùng tương đương | `RateLimitResponseDecoratorFilterTest`: kiểm tra status 429 kích hoạt envelope `ApiResponse.error`, gắn `Retry-After: 1`, tăng metric counter; các status 200/OK giữ nguyên body. |
| **U2** | Safe Logging | Kiểm thử biên & An toàn | `GatewaySafeLoggingFilterTest`: kiểm tra gắn `X-Trace-Id`, đọc span/traceparent, kiểm tra các luồng log không văng exception, không rò rỉ token/password. |
| **U3** | Error Handling | Phân vùng lỗi hạ tầng | `GatewayErrorWebExceptionHandlerTest`: kiểm tra các exception 503 (ConnectException), 500, 404 đều trả về đúng schema JSON `ApiResponse.error`. |
| **U4** | Burst Simulation | Bảng quyết định & Kiểm thử tải | `GatewayRateLimitingSimulationTest`: mô phỏng gọi lặp 10 requests liên tiếp với burstCapacity=5; kiểm chứng 5 request đầu pass 200, 5 request sau bị từ chối 429 kèm đầy đủ headers và body envelope. |

---

## Kết quả đo thực nghiệm p50/p95 (NFR / SLA)

Kết quả đo thực tế khi khởi chạy trực tiếp `api-gateway` kết nối Redis live (`localhost:6379`) qua script `scripts/benchmark_gateway_performance.py`:
- **Môi trường đo:** macOS Apple Silicon, Java 17, Spring Cloud Gateway (Netty reactive), Redis 7 cục bộ.

```
================================================================================
         KẾT QUẢ ĐO THỰC NGHIỆM ĐỘ TRỄ & NĂNG SUẤT (SE214-39 NFR / SLA)        
================================================================================
Kịch bản (Scenario)                        Total  p50 (ms)  p90 (ms)  p95 (ms)  p99 (ms)  Max (ms)  Throughput  429 Rejects
-------------------------------------------------------------------------------------------------------------------
Actuator Health (/actuator/health)         100    2.74      4.24      5.01      6.23      6.44      1491.5      0
Places Read (/api/places)                  100    3.65      5.83      9.07      74.93     75.64     655.9       0
Auth Password Reset Request                100    2.09      3.41      4.59      8.91      9.02      1827.1      100
Burst Rate Limit Check (/api/auth/login)   100    2.46      3.26      3.90      4.51      4.77      1862.7      100
-------------------------------------------------------------------------------------------------------------------
```

**Nhận xét NFR & Kết luận:**
- Độ trễ $p50$ của các endpoint dữ liệu (Places Read) đạt ~3.65ms, $p95$ đạt ~9.07ms, năng suất đạt >650 req/s.
- Endpoint Actuator Health phản hồi cực nhanh với $p50$ ~2.74ms, thông lượng đạt ~1491 req/s.
- Tốc độ xử lý từ chối khi vượt hạn mức Rate Limit (429) đạt $p50$ ~2.46ms, $p95$ ~3.90ms với thông lượng >1800 req/s, đảm bảo khả năng ngắt tải xấu trước khi tràn vào downstream services.
- Cấu hình hạn mức `replenishRate` và `burstCapacity` hoàn toàn đáp ứng các mục tiêu hiệu năng SLA của hệ thống.

---

## Kết quả chạy kiểm thử tự động

```sh
JAVA_HOME="$(/usr/libexec/java_home -v 17)" mvn -f infra/api-gateway/pom.xml test
```

```
[INFO] Running com.socialapp.gateway.config.TrustedProxyClientIpResolverTest
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0
[INFO] Running com.socialapp.gateway.filter.JwtAuthenticationFilterTest
[INFO] Tests run: 23, Failures: 0, Errors: 0, Skipped: 0
[INFO] Running com.socialapp.gateway.filter.GatewayRateLimitingSimulationTest
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
[INFO] Running com.socialapp.gateway.filter.GatewaySafeLoggingFilterTest
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0
[INFO] Running com.socialapp.gateway.filter.RateLimitResponseDecoratorFilterTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0
[INFO] Running com.socialapp.gateway.error.GatewayErrorWebExceptionHandlerTest
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0
[INFO] 
[INFO] Results:
[INFO] Tests run: 47, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

Toàn bộ **47/47 tests** của module `infra/api-gateway` đều **PASS 100%** trên lần chạy module sau sửa; số đếm gồm 23 test `JwtAuthenticationFilter`, 8 test `GatewayErrorWebExceptionHandler`, 7 test `GatewaySafeLoggingFilter` và 9 test từ các suite gateway còn lại.

---

## File thay đổi trong ticket

- `infra/api-gateway/src/main/java/com/socialapp/gateway/filter/RateLimitResponseDecoratorFilter.java` (Mới)
- `infra/api-gateway/src/main/java/com/socialapp/gateway/filter/GatewaySafeLoggingFilter.java` (Mới)
- `infra/api-gateway/src/main/java/com/socialapp/gateway/error/GatewayErrorWebExceptionHandler.java` (Mới)
- `infra/api-gateway/src/main/resources/application.yml` (Cập nhật default rate limits theo thực nghiệm)
- `infra/no-docker/config/grafana/service-overview.json` (Bổ sung 2 panels theo dõi rate limit và gateway error)
- `scripts/benchmark_gateway_performance.py` (Script đo lường p50/p95 thực nghiệm NFR)
- `infra/api-gateway/src/test/java/com/socialapp/gateway/filter/RateLimitResponseDecoratorFilterTest.java` (Mới)
- `infra/api-gateway/src/test/java/com/socialapp/gateway/filter/GatewaySafeLoggingFilterTest.java` (Mới)
- `infra/api-gateway/src/test/java/com/socialapp/gateway/filter/GatewayRateLimitingSimulationTest.java` (Mới)
- `infra/api-gateway/src/test/java/com/socialapp/gateway/error/GatewayErrorWebExceptionHandlerTest.java` (Mới)
- `docs/SE214-39-nghiem-thu.md` (Tài liệu nghiệm thu)
