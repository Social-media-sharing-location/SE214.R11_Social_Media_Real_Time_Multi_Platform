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

Gemini uses `GEMINI_CHAT_MODEL` (default `gemini-3.5-flash-lite`). Set
`OPENAI_API_KEY` to enable fallback with `OPENAI_CHAT_MODEL` (default
`gpt-4.1-mini`). `CHATBOT_MODEL_PRICES` maps model names to
`[prompt, completion]` USD per million tokens. Estimated cost uses the
standard token rates. `CHATBOT_DAILY_TOKEN_BUDGET` defaults to 150,000 actual
tokens per caller per UTC day. Each admitted call can finish before its
reported token usage is available. Subsequent calls check the updated budget.
[Gemini pricing](https://ai.google.dev/gemini-api/docs/pricing#gemini-3.5-flash-lite) ·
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
- Bước 3. The agent checks the budget before each model step. If all four tool-enabled steps request tools, the agent makes a final call with tools disabled.
- Bước 4. Tool Commands in a step run concurrently. The route sends their statuses before execution and forwards results in call order. Untrusted review text reaches the model only as bounded tool-result JSON, with author identity kept server-side (NFR-10).
- Bước 5. The output chain verifies caller-visible place links and numeric claims, restores place references when needed and answers author questions from the BR-09 projection. Structured cards and tables carry ratings and review counts.
- Bước 6. While location is unresolved, the route buffers progress and prose so a later tool can request location without emitting a partial answer. Requests with a location decision stream validated deltas as they become available. Redis records reported usage and releases the lease before `done`. A failed turn ends with an `error` code.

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
| `my_recommendations` | Read the caller's personalized recommendations. |
| `friends_reviews` | Find places rated highly by the caller's friends. |
| `my_location` | Estimate the caller's area from the nearest catalog place and show places nearby. The server writes the answer. |
| `my_reviews` | Read the caller's published reviews by newest first, up to 3 pages of 50 and up to 10 returned matches. |
| `compare_places` | Compare two to four places using verified facts. |
| `plan_itinerary` | Rank catalog places and offer up to three routes by area or from the caller's current location. |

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
