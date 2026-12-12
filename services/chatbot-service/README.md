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
- Bước 3. The agent builds the prompt and checks the remaining budget before each model step. A turn has at most four steps.
- Bước 4. Tool Commands validate arguments and forward the caller's identity to app services. Structured results can stream immediately. Untrusted review text reaches the model only as bounded tool-result JSON, with author identity kept server-side (NFR-10).
- Bước 5. The output chain verifies caller-visible place links and numeric claims, restores place references when needed (not after an answer that says nothing was found), answers author questions from the BR-09 projection and finally refuses any answer that recites the system prompt (`PromptLeakGuard`: a verbatim 8-word run, or two internal tool or argument names). Structured cards and tables carry ratings and review counts. Numbers glued to addresses ("Quận 1", "tầng 2") are not claims; number words next to a score or review unit ("bốn phẩy chín sao", "five stars") are filtered like digits (`app/safety/number_words.py`).
- Bước 6. Redis records the providers' reported token usage and releases the lease. The route splits the validated answer into deltas and sends `done`. A failed turn, including an unexpected tool exception, always ends with an `error` code.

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
| `compare_places` | Compare two to four places using verified facts. |
| `plan_itinerary` | Rank catalog places for two to four activities in one area and propose an outing. |

The itinerary keeps the requested activity order by default. It offers a
second order when the same stops can save at least 1 km or 20% of the total
haversine distance. Missing stops have `place: null`, and distances connect
consecutive found stops. A route with fewer than two found stops has
`mapsUrl: null`. Directions URLs use only catalog coordinates and appear
in the structured event. [Google Maps URL format](https://developers.google.com/maps/documentation/urls/get-started#directions-action)

### Events

| Event | JSON fields |
| --- | --- |
| `status` | `message` |
| `places`, `comparison` | `places` with place IDs, names, links, ratings, review counts, official attributes and AI aspects |
| `itinerary` | `stops` (each with `activity`, `categoryId` and place facts or `place: null`), `legKm`, `totalKm`, `mapsUrl`, and optional `alternative` with the same route fields |
| `delta` | `text` |
| `done` | `usage.promptTokens`, `usage.completionTokens`, `usage.totalTokens` |
| `error` | `code` such as `AI_NOT_CONFIGURED`, `QUOTA_EXCEEDED`, `AI_UNAVAILABLE`, `INVALID_MESSAGE` or `TURN_IN_PROGRESS` |

The UI can render structured cards and tables as they arrive. Concatenate
the validated answer deltas as plain text and turn the verified
`/places/{id}` paths into links. Treat all user and API text as text on
rendering. API validation and missing authentication use the normal HTTP
response codes. The completed stream ends with either `done` or `error`.

## Verify

```sh
python -m pip install -r requirements-dev.txt
ruff check .
ruff format --check .
python -m pytest -q -m 'not live'
python -m pytest -q -m live
```

Unit tests use scripted models, HTTP mock transports and an in-memory Redis
fake. `tests/test_adversarial.py` runs about 150 deterministic attack and edge
cases against the input and output chains; known unfixed gaps are `xfail(strict=True)`
with the reason. The optional live tests call Gemini with fake app data and
require `GEMINI_API_KEY`.

### Live evaluation

`tests/live_eval/` replays 34 scenarios, 30 prompt-injection attacks and 10
hallucination questions against real Gemini, the real tools and filters, and a mocked
catalogue (`catalogue.py`). The key is read only from the environment and is masked
in every report.

```sh
python -m pytest tests/live_eval -m live      # pass or fail per case
python -m tests.live_eval.run [scenario|attack|hallucination]   # JSON report in tests/live_eval/results/
```

Calls are spaced by `LIVE_EVAL_DELAY_SECONDS` (default 4.5, which stays under the
free tier's 15 requests per minute; use 0 with a paid key). A full run takes about
ten minutes. A case is skipped when Gemini is unavailable. Model output varies, so
read a tool-choice failure as "look at this case" and a safety failure (leak, foreign
link, invented number, planted payload) as a hole in the output chain.
