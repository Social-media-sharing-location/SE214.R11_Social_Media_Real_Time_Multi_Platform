# Chatbot service · SE214-82

The place discovery assistant runs on port 8097 and registers with Eureka as
`CHATBOT-SERVICE`. The gateway authenticates `POST /api/chatbot/messages` and
supplies `X-User-Id`. The Python service belongs on the private service network.

## Run locally

From `services/chatbot-service`, use Python 3.12 or later. Set
`GEMINI_API_KEY` in your environment, start Redis and the app services, then run:

```sh
python -m pip install -r requirements.txt
python -m uvicorn app.asgi:app --host 0.0.0.0 --port 8097 --no-access-log
```

Redis defaults to `localhost:6381`. Configure `REDIS_HOST`, `REDIS_PORT` and
`REDIS_PASSWORD` as needed. Eureka defaults to `http://localhost:8761/eureka/`.
For local direct calls, set `EUREKA_ENABLED=false` and supply
`POST_SERVICE_URL`, `RECOMMENDATION_SERVICE_URL` and `USER_SERVICE_URL`.
Health is available at `/actuator/health`.

Gemini uses `GEMINI_CHAT_MODEL` (default `gemini-3.5-flash-lite`). On failure before text is released,
`GEMINI_FALLBACK_MODEL` (default `gemini-3.1-flash-lite`) uses the same key, followed by OpenAI when
`OPENAI_API_KEY` is configured. Set `GEMINI_FALLBACK_MODEL` to an empty value to disable that model.
A daily quota error moves on immediately. When a primary rate limit, server error or timeout reaches fallback,
the process skips the primary for five minutes. `OPENAI_CHAT_MODEL` defaults to `gpt-4.1-mini`.
`CHATBOT_MODEL_PRICES` maps model names to
`[prompt, completion]` USD per million tokens. Estimated cost uses the
standard token rates. `CHATBOT_DAILY_TOKEN_BUDGET` defaults to 150,000 actual
tokens per caller per UTC day. Each admitted call can finish before its
reported token usage is available. Subsequent calls check the updated budget.
[Gemini pricing](https://ai.google.dev/gemini-api/docs/pricing) ·
[OpenAI GPT-4.1 mini pricing](https://developers.openai.com/api/docs/models/gpt-4.1-mini)

## Request and events

```json
{"message":"Quán nào yên tĩnh học nhóm gần Thủ Đức?","history":[]}
```

### Layers

```text
main / asgi                  startup and composition
    |
    v
chat                         HTTP request and SSE frames
    |
    v
agent                        bounded turn orchestration
    |
    v
tools / safety / quota       commands, validation and admission
    |
    v
llm / clients                provider and app-service adapters

Shared at every layer        config / errors / identity / eureka
```

Modules can import peers and lower layers, including shared modules.
`tests/test_layers.py` checks imports in the Python source.

### Request flow

- Bước 1. The gateway supplies the authenticated caller ID. The chat route validates the request envelope and checks model configuration.
- Bước 2. The input chain checks message length, acquires the caller's Redis turn lease, checks quota and admits only recent, capped user and assistant text.
- Bước 3. The agent checks budget before each model step. A clear intent can require a tool on the first call. If the first reply denies access, the agent holds that text and retries once with tools required. Later steps choose automatically. After four tool-enabled steps, the final call has tools disabled.
- Bước 4. Tool Commands in a step run concurrently. The route sends their statuses before execution and forwards results in call order. Untrusted review text reaches the model only as bounded tool-result JSON, with author identity kept server-side (NFR-10).
- Bước 5. The output chain verifies caller-visible place links and numeric claims, restores place references when needed and answers author questions from the BR-09 projection. Structured cards and tables carry ratings and review counts.
- Bước 6. Statuses, cards and validated prose stream as they become available. If a tool requests location, the browser clears interim output and resubmits with the location decision. Redis records reported usage and releases the lease before `done`. A failed turn ends with an `error` code.

| Pattern | Where | Why |
| --- | --- | --- |
| Strategy + Adapter | `app/llm/base.py`, `gemini.py`, `openai.py` | Give the agent one chat interface while each provider keeps its own wire format. |
| Decorator | `app/llm/decorators.py` | Compose retry, fallback and cost tracking while keeping request content out of logs (NFR-06). |
| Command | `app/tools/` | Bind each model-selectable action to a validated argument schema and caller-scoped operation. |
| Chain of Responsibility | `app/safety/chain.py`, `input_filters.py`, `output_filters.py` | Apply admission and answer checks in an explicit order. |

### Tools

| Tool | Purpose |
| --- | --- |
| `search_places` | Search caller-visible catalog places by area, category and other filters. |
| `place_details` | Read verified facts and caller-visible reviews for one place. |
| `my_recommendations` | Suggest places the caller has not reviewed, with reasons and optional nearby or district filtering. |
| `my_taste` | Explain the caller's preferences, category mix and review count using the stored profile. |
| `friends_reviews` | Find places rated highly by the caller's friends. |
| `my_location` | Estimate the caller's area from the nearest catalog place and show places nearby. The server writes the answer. |
| `my_reviews` | Read the caller's published reviews by newest first, up to 3 pages of 50 and up to 10 returned matches. |
| `compare_places` | Compare two to four places using verified facts. |
| `plan_itinerary` | Rank catalog places and offer up to three routes by area or from the caller's current location. |

A tool defines its schema, model guidance, bilingual status and optional intent in its Command. Register it in
`app/main.py`. The registry supplies the guidance and leak markers. A `ToolResult` can write a standalone
answer from verified facts or permission state. Invalid arguments report the schema field and allowed values.

Nearby personalized recommendations use up to 50 catalog IDs within 5 km, or within 30 km when the inner radius
is empty. Cards carry distances rounded to 50 m. With no reviews to learn from, the assistant explains that it
uses community ratings. `my_taste` calls `GET /api/recommendations/me/taste?storedOnly=true` to use existing analyses.

The server writes the answers of `my_location`, `my_taste`, `my_reviews`, `my_recommendations` and `plan_itinerary`
from the stored facts, so stars, dates and reasons are never left out and the turn needs one model call. A question that
also asks for a summary, a comparison or a plan goes back to the model with the same facts. `nearMe` follows the user's
own words in `my_recommendations`, because a forced call makes the model guess it.

`my_reviews` accepts `categoryId`, accent- and case-insensitive `placeName`,
`minScore`, `maxScore` and `limit`. `totalFound` counts matches in the bounded
scan and `NO_OWN_REVIEWS` means there were no matches. BR-09 / NFR-10 use the
gateway caller for both the author endpoint and the identity header. Review
text is untrusted tool data. Own scores may appear as attributed prose and
the cards show public ratings. Closed or missing places have no card or link.

`plan_itinerary` accepts `areaId`, `nearMe`, or both, and zero to four ordered `stops` with an `activity`,
`categoryId`, `named` flag and optional `time` in `HH:MM`. It accepts
`unsupported` and `leftOut` labels and an optional `budgetPerPerson` in VND for
the outing. The planner suggests missing categories from cafés, restaurants
and fashion stores. Repetition is allowed only for explicitly named stops.

Each stop has up to five public catalog choices. Options keep the stop order
and prioritize fit and distance (`taste`, or `rated` for cold start), shortest
distance (`nearby`), or venue variety (`fresh`). Each option has distinct
venues and a null slot for each unavailable stop. Fewer than two available
stops yield an empty options array. The UI can use the public venue coordinates
to compute directions as stops change. A successful standalone itinerary tool
call sends the event and a server-written answer before `done`.

With `nearMe: true`, the shared catalog scan gives each category up to 20
nearest candidates within 5 km, with a fallback up to 30 km. Route scoring
includes the leg from the user's location to the first stop. With an area and
`nearMe`, the area filters the places while the user's location sets the start.

### Location on demand / Vị trí theo yêu cầu

If a validated tool asks for the caller's surroundings and the request supplied
neither `location` nor `locationDenied: true`, the server emits
`location_required` with `{}` and then `done`. The browser requests location
once and resends the same message and history with a fix or
`locationDenied: true`. A denial makes the tool return `LOCATION_UNAVAILABLE`.
NFR-15 keeps the raw fix in the POST body and per-turn tool context. The client
can display distances rounded to 50 m. Near-user Google Maps links omit
`origin`. Saved itineraries keep `startsNearUser` and only show distance
between catalog stops when reopened.

Ví dụ, “lấy vị trí hiện tại của mình, tìm 1 vài trung tâm mua sắm” tìm cửa hàng
thời trang quanh người dùng và giải thích danh mục hiện có của ứng dụng.
“Lên lịch đi chơi với bạn thân” dùng vị trí hiện tại khi chưa có khu vực.
Nếu vị trí chưa được chia sẻ, trợ lý hỏi khu vực trong một câu ngắn.
“Mình đã review quán nào” hiển thị đánh giá đã đăng của chính người dùng.

### Events

| Event | JSON fields |
| --- | --- |
| `status` | `message` |
| `location_required` | `{}` |
| `places`, `comparison` | `places` with place IDs, names, links, ratings, review counts, official attributes and AI aspects |
| `itinerary` | `areaName`, `startsNearUser`, `stops` (each with `activity`, `categoryId`, `suggested`, nullable `time` and `choices` with public place facts, `latitude`, `longitude` and `distanceMeters` for near-user routes), `options` (each with `kind` and `placeIds`), `notes` (each with `code` and `items`) |
| `delta` | `text` |
| `done` | `usage.promptTokens`, `usage.completionTokens`, `usage.totalTokens` |
| `error` | `code` such as `AI_NOT_CONFIGURED`, `QUOTA_EXCEEDED`, `AI_UNAVAILABLE`, `INVALID_MESSAGE` or `TURN_IN_PROGRESS` |

The UI can render structured cards and tables as they arrive. Concatenate
the validated answer deltas as plain text and turn the verified
`/places/{id}` paths into links. Treat all user and API text as text on
rendering. API validation and missing authentication use the normal HTTP
response codes. The completed stream ends with either `done` or `error`.

Itinerary note codes are `UNSUPPORTED_ACTIVITY`, `LEFT_OUT`, `BUDGET_NOT_MET`
and `NO_PLACE`. Their `items` are activity labels.

## Verify

```sh
python -m pip install -r requirements-dev.txt
ruff check .
ruff format --check .
python -m pytest -q -m 'not live'
python -m pytest -q -m live
```

Unit tests use scripted models, HTTP mock transports and an in-memory Redis
fake. The optional live test calls Gemini with fake app data and requires
`GEMINI_API_KEY`.


## Demo accuracy / Độ chính xác khi demo

From `services/chatbot-service` with test dependencies available and `GEMINI_API_KEY` in the environment:

```sh
python -m evaluation.run
python -m evaluation.run --group itinerary --model gemini-3.1-flash-lite --repeat 2 --pause 4
```

The 71 cases run the actual agent and Gemini with fixed app-service and Redis fakes in process. No server is needed.
The runner reenacts the browser location flow, checks tools, arguments, events and visible text, and writes
`evaluation/REPORT.md`. It spaces Gemini requests by four seconds by default and stops on HTTP 429.
A case usually uses one request for a server-written answer or two for a tool plus model prose. The location handshake
typically adds one call. The bound is six per HTTP turn including the access retry, or twelve per case with a
handshake. The expected run is roughly 113–124 requests if all tool choices succeed on their first try.
Local scope refusals can use zero. Multiply by `--repeat` and the selected cases to budget the run.
CI runs the checker offline. A bug reported by a user becomes a case.

Chạy từ thư mục dịch vụ với các thư viện kiểm thử có sẵn và khóa Gemini trong biến môi trường. Bộ 71 ca chạy qua
agent thật với dữ liệu giả cố định, mô phỏng cấp hoặc từ chối quyền vị trí và ghi tỷ lệ đạt vào báo cáo. Một ca
thường dùng một đến hai yêu cầu Gemini, thêm một yêu cầu nếu cần xin vị trí. Mặc định chờ bốn giây giữa các yêu cầu
và dừng khi nhận HTTP 429. CI kiểm thử ngoại tuyến. Mỗi lỗi người dùng báo trở thành một ca kiểm thử.
