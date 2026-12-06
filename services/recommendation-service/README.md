# recommendation-service (Python)

"Gu của bạn" (SE214-80): an LLM reads the reviews a user wrote (aspect-based sentiment analysis + embeddings) and
builds a taste profile that only that user can see and correct. Python because the next stories (SE214-81+) add
learning with numpy / scikit-learn. FastAPI + SQLAlchemy 2 + Alembic, PostgreSQL `recommendation_db`, port 8096,
registered in Eureka as `RECOMMENDATION-SERVICE` (the gateway route `lb://RECOMMENDATION-SERVICE` is unchanged).

## Endpoints (behind the gateway, which sets `X-User-Id`)
- `GET /api/recommendations/me/taste`
- `PUT /api/recommendations/me/taste/aspects/{key}` with `{"hidden": true|false}` ("Không đúng")
- `GET /actuator/health`

Data comes from post-service's internal `GET /internal/reviews/taste-input` (read-only; found through Eureka).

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
