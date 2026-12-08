# recommendation-service (Python)

"Gu của bạn" (SE214-80): an LLM reads the reviews a user wrote (aspect-based sentiment analysis + embeddings) and
builds a taste profile that only that user can see and correct. Python because the next stories (SE214-81+) add
learning with numpy / scikit-learn. "Khám phá cho bạn" (SE214-81) reuses those signals to rank active places.
FastAPI + SQLAlchemy 2 + Alembic, PostgreSQL `recommendation_db`, port 8096,
registered in Eureka as `RECOMMENDATION-SERVICE` (the gateway route `lb://RECOMMENDATION-SERVICE` is unchanged).

## Endpoints (behind the gateway, which sets `X-User-Id`)
- `GET /api/recommendations/me/taste`
- `PUT /api/recommendations/me/taste/aspects/{key}` with `{"hidden": true|false}` ("Không đúng")
- `GET /api/recommendations` trả về `items`, `surprise`, `coldStart`, `profileConfidence` và `modelVersion`.
  `limit` mặc định 10, tối đa 30. `intent` nhận `study`, `date`, `quick`, `chill`. Giá trị khác trả 400.
  `locale` nhận `vi` (mặc định) hoặc `en` cho nội dung lý do. Vị trí có thể gửi qua `X-Recommendation-Origin`
  hoặc cặp tham số `lat` và `lng`.
- `POST /api/recommendations/{placeId}/dismiss` ẩn gợi ý. Body tùy chọn chứa `position` và `modelVersion`.
  `DELETE /api/recommendations/{placeId}/dismiss` hoàn tác.
- `PUT` và `DELETE /api/recommendations/saved/{placeId}` lưu hoặc bỏ lưu quán.
  `GET /api/recommendations/saved` trả danh sách của người gọi, gồm tên, danh mục, điểm và thời điểm lưu.
- `POST /api/recommendations/events` nhận `{modelVersion, events: [{placeId, type, position}]}` với
  `type` là `impression` hoặc `click`, và vị trí bắt đầu từ 1.
- `GET /actuator/health`

## Kiến trúc

```text
HTTP / X-User-Id        taste/router.py              recommendations/router.py
                              │                                │
Điều phối                taste/service.py  ←  recommendations/service.py
                              │                       │        │
Miền thuần               taste/calculator.py           │        ├─ candidates → intents / scoring / MMR
                                                      │        ├─ presentation.py · reasons.py
                                                      │        └─ profile.py
Adapters               client/* · analysis/* · ai/* · PostgreSQL stores
```

Router xử lý hợp đồng HTTP và danh tính từ gateway. Tầng điều phối gọi adapter qua các interface đầu vào
và truyền dữ liệu vào các hàm miền thuần. Miền thuần không import HTTP client, ORM hay cấu hình triển khai.
`app/main.py` ghép các dependency và khởi tạo migration trước khi phục vụ HTTP.

- **SE214-80 · Gu của bạn.** Theo `taste/router.py` → `TasteProfileService.snapshot` →
  `PostTasteClient.taste_input`. `analysis/service.py` dùng các Strategy và Adapter Gemini/OpenAI,
  kiểm tra hash nội dung và claim PostgreSQL trước khi gọi AI. `taste/calculator.py` tính interest,
  strictness, confidence và vector. Service áp dụng các mục người dùng ẩn rồi lưu `user_taste_vector`.
- **SE214-81 · Khám phá cho bạn.** Theo `recommendations/service.py` từ Bước 1 đến Bước 7.
  `place_profiles.py` tái sử dụng phân tích theo review của SE214-80, tính sentiment, số lượt nhắc
  và trung bình embedding. Cache dùng fingerprint của tập review, nội dung và điểm thuộc tính.
  Khi còn review chờ AI, lần tải sau tiếp tục xử lý theo giới hạn phân tích đang cấu hình.
  Composite hợp nhất ứng viên từ TasteMatch, Quality, Nearby, Friends và NewPlaces theo ID.
  Service loại quán người dùng đã review hoặc ẩn, áp dụng trọng số intent cho khía cạnh hiện có rồi xếp bằng MMR.
  `reasons.py` chọn tối đa ba lý do và một nhãn ngắn theo đóng góp có bằng chứng. `presentation.py` đặt tier
  theo hai tín hiệu gu gốc và chọn một đoạn trích đã phân tích. Ô bất ngờ lấy một quán khác hero từ NewPlaces
  (tối đa ba lượt đánh giá). Độ hiểu gu dùng W/(W+3), với W là số review sau suy giảm theo thời gian.
  Hai review mới cho W = 2 và độ hiểu 40%.
- **Lưu và hoàn tác.** Router chuyển danh tính người gọi vào service. Service lấy thông tin quán qua
  đầu vào đọc hiện có của post-service. Store đọc và xoá theo cặp người dùng–địa điểm. Migration 0003
  thêm `recommendation_saved_place` và cho phép sự kiện `save`. Lần lưu mới ghi cả bookmark và sự kiện
  trong một giao dịch. Hoàn tác xoá dismissal của người gọi, giữ lại lịch sử sự kiện.
- **Cấu hình.** `recommendations/domain.py::RankingConfig` chứa trọng số, trung bình prior 3.8
  với sức nặng tương đương 10 review, bán rã khoảng cách 2 km, ngưỡng cosine bỏ qua 0.85,
  và MMR λ = 0.85. Mỗi danh mục có tối đa 4 vị trí trong top 10. Tập ứng viên ít danh mục có thể
  trả ít hơn 10 kết quả. Cold start dùng chất lượng, khám phá và các tín hiệu vị trí/bạn bè nếu có.
- **Dữ liệu đọc.** Qua Eureka, post-service cung cấp `/internal/reviews/taste-input` và
  `/internal/places/recommendation-input` phân trang theo ID. Điểm R và số review chính thức
  dùng lại `ReviewScoring` của post-service (invariant 8.3-7). Chỉ địa điểm active, đang hoạt động và
  chưa bị nhập vào địa điểm khác được đề xuất (BR-37, BR-40). User-service cung cấp
  `/internal/users/recommendation-relationships` gồm bạn bè đã chấp nhận và chặn cả hai chiều.
- **Quyền riêng tư.** Post-service bỏ ID tác giả của review FRIENDS trước khi trả dữ liệu (BR-09).
  Hồ sơ chung có thể dùng nội dung ẩn danh. Tín hiệu bạn bè chỉ dùng review PUBLIC và chỉ hiện số bạn bè.
  Đoạn trích chỉ dùng review PUBLIC của tác giả không bị chặn, kiểm tra lại nội dung với phân tích đã lưu.
  Nếu người xem có quan hệ chặn, lý do và vector theo người xem dùng review PUBLIC của tác giả đã lọc.
  NFR-15 giữ lat/lng trong request, xoá query khỏi access log của Uvicorn và đặt `Cache-Control: private, no-store`.
  Trang web gửi cặp toạ độ qua header `X-Recommendation-Origin` để URL ghi khi proxy lỗi không chứa vị trí.
  Gateway ghi path và cấu hình ingress cần dùng path cho access log.
- **Migration 0002.** `place_ai_profile` chứa fingerprint, thống kê khía cạnh, vector, cờ hoàn tất và thời điểm cập nhật.
  `recommendation_dismissal` khóa theo người dùng và địa điểm. `recommendation_event` lưu người dùng,
  địa điểm, loại sự kiện, vị trí, thời điểm và phiên bản mô hình. Dismiss và sự kiện đầu tiên được ghi chung giao dịch.

## Đánh giá offline

Chạy `python -m pip install -r evaluation/requirements.txt` và `python -m evaluation.run` từ
thư mục service. Báo cáo và biểu đồ xuất ở `evaluation/`. Dữ liệu, cảm xúc và vector dùng trong phép thử
đều được mô phỏng với seed cố định. Ranker AI gọi cùng hàm tính điểm và MMR với API.

## Run
```bash
python -m venv .venv && . .venv/bin/activate        # Windows: .runtime\venvs\recommendation-service via Build.ps1
pip install -r requirements-dev.txt
uvicorn app.asgi:app --port 8096                     # runs Alembic migrations on startup
```

## Test and lint (needs a real PostgreSQL: the claim and unique-label guarantees are database features)
```bash
ruff check . && ruff format --check .
python -m pytest            # database recommendation_test is created on DB_HOST:DB_PORT with DB_USER/DB_PASSWORD
GEMINI_API_KEY=... python -m pytest tests/test_live_gemini.py   # real Gemini call, skipped without a key
```

## Environment
| Variable | Default |
|---|---|
| `SERVER_PORT` | 8096 |
| `DB_HOST` `DB_PORT` `DB_USER` `DB_PASSWORD` `DB_NAME` | localhost, 5432, sma, sma, recommendation_db |
| `CLOUD_POSTGRES_JDBC_URL` `CLOUD_POSTGRES_USERNAME` `CLOUD_POSTGRES_PASSWORD` | cloud-free profile; `currentSchema` becomes the search_path (`sma_recommendation`) |
| `EUREKA_URI` / `EUREKA_ENABLED` / `EUREKA_INSTANCE_HOST` | http://localhost:8761/eureka/ / true / auto |
| `POST_SERVICE_URL` | empty: discover POST-SERVICE in Eureka |
| `AI_PROVIDER` | `gemini` (or `openai`) |
| `GEMINI_API_KEY` `GEMINI_CHAT_MODEL` `GEMINI_EMBEDDING_MODEL` | -, gemini-3.5-flash-lite, gemini-embedding-001 (768 dims) |
| `OPENAI_API_KEY` `OPENAI_CHAT_MODEL` `OPENAI_EMBEDDING_MODEL` | -, gpt-4o-mini, text-embedding-3-small |
| `TASTE_MAX_NEW_ANALYSES` | 15 new LLM analyses per request |
| `TASTE_ANALYSIS_CLAIM_TIMEOUT_SECONDS` | 300 |

Without an API key the service still serves stored analyses and reports `aiConfigured=false`; it never invents AI output.
Keys come only from the environment and are never logged.
