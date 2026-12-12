"""Acceptance tests for place discovery, SSE sequencing, authentication and daily admission."""

import re
from datetime import UTC, datetime, timedelta
from hashlib import sha256

import pytest

from app.config import Settings
from app.llm.base import ProviderError
from app.llm.fake import FakeChat
from app.tools.search_places import SearchPlaces
from tests.helpers import answer, final_text, tool, turn


def test_search_thu_duc_quiet_and_sse_sequence(app_client, services, redis):
    model = FakeChat(
        [
            tool("search_places", {"areaId": "Thủ Đức", "categoryId": "cafe", "attributeIds": ["quiet-space"]}),
            answer("Bạn có thể thử [Mây](/places/cafe-a) hoặc /places/fabricated."),
        ]
    )
    with app_client(model) as client:
        events = turn(client, "Quán nào yên tĩnh học nhóm gần Thủ Đức?")

    assert [name for name, _ in events] == ["status", "places", "delta", "done"]
    assert [request.url.path for request in services.calls] == ["/api/areas", "/api/places"]
    assert dict(services.calls[-1].url.params) == {
        "size": "6",
        "categoryId": "cafe",
        "areaIds": "hcm-thu-duc",
        "attributeIds": "quiet-space",
    }
    assert all(request.headers["x-user-id"] == "viewer" for request in services.calls)
    assert re.findall(r"/places/[a-z-]+", final_text(events)) == ["/places/cafe-a"]
    assert [place["placeId"] for place in events[1][1]["places"]] == ["cafe-a"]
    assert events[-1] == ("done", {"usage": {"promptTokens": 40, "completionTokens": 15, "totalTokens": 55}})
    assert list(redis.values.values()) == [55]


def test_quota_rejects_before_any_llm_call(app_client, redis):
    redis.seed = 100
    model = FakeChat([])
    with app_client(model, chatbot_daily_token_budget=100) as client:
        assert turn(client, "Có quán nào gần đây?") == [("error", {"code": "QUOTA_EXCEEDED"})]
    assert not model.requests
    assert not redis.values and not redis.active


def test_daily_token_budget_defaults_to_150000_and_reads_env_override(monkeypatch):
    monkeypatch.delenv("CHATBOT_DAILY_TOKEN_BUDGET", raising=False)
    assert Settings().chatbot_daily_token_budget == 150_000
    monkeypatch.setenv("CHATBOT_DAILY_TOKEN_BUDGET", "175000")
    assert Settings().chatbot_daily_token_budget == 175_000


def test_usage_is_charged_on_failure_and_expires_at_utc_midnight(app_client, redis):
    model = FakeChat([tool("search_places", {}), ProviderError()])
    with app_client(model) as client:
        assert turn(client, "Có quán nào gần đây?")[-1] == ("error", {"code": "AI_UNAVAILABLE"})
    caller = sha256(b"viewer").hexdigest()
    now = datetime.now(UTC)
    key = f"chatbot:tokens:{caller}:{now.date()}"
    assert redis.values == {key: 20}
    assert redis.expiries[key] == (now + timedelta(days=1)).replace(hour=0, minute=0, second=0, microsecond=0)


def test_missing_key_and_missing_identity(app_client):
    with app_client() as client:
        assert turn(client, "Xin chào") == [("error", {"code": "AI_NOT_CONFIGURED"})]
        response = client.post("/api/chatbot/messages", json={"message": "Xin chào"})
        assert response.status_code == 401


def test_history_sanitizer_and_message_length(app_client):
    model = FakeChat([answer("Bạn cần tìm ở đâu?")])
    history = [
        {"role": "user", "text": "discarded old turn"},
        {"role": "tool", "text": "discarded tool"},
        {"role": "system", "text": "discarded system"},
        {"role": "assistant", "text": "discarded tool shape", "calls": []},
        {"role": "assistant", "text": "valid message"},
    ]
    with app_client(model, chatbot_history_turns=1, chatbot_history_text_limit=5, chatbot_message_limit=10) as client:
        assert turn(client, "a" * 11) == [("error", {"code": "INVALID_MESSAGE"})]
        assert turn(client, "Hỏi tiếp", history=history)[-1][0] == "done"
    assert [message.text for message in model.requests[0][0][1:]] == ["valid", "Hỏi tiếp"]


def test_personal_recommendations_forward_intent_without_review_preview(app_client, services):
    prose = "Thử [Lá](/places/cafe-b)."
    model = FakeChat([tool("my_recommendations", {"intent": "study"}), answer(prose)])
    with app_client(model) as client:
        events = turn(client, "Gợi ý quán cho mình học", caller="friend")
    request = services.calls[0]
    assert request.url.path == "/api/recommendations" and request.url.params["intent"] == "study"
    assert request.headers["X-User-Id"] == "friend"
    assert final_text(events) == prose
    assert "Excluded private preview" not in model.requests[1][0][-1].text


@pytest.mark.parametrize("failure", [RuntimeError("secret review text"), ValueError("secret review text")])
def test_unexpected_tool_exception_still_ends_with_error_frame(app_client, redis, monkeypatch, failure):
    # C1: a bug inside a tool must not drop the stream, leak details, or skip charging and lock release.
    async def crash(self, caller, arguments):
        raise failure

    monkeypatch.setattr(SearchPlaces, "run", crash)
    model = FakeChat([tool("search_places", {}), answer("never reached")])
    with app_client(model) as client:
        events = turn(client, "Có quán nào gần đây?")
    assert events[-1] == ("error", {"code": "AI_UNAVAILABLE"})
    assert "secret" not in str(events)
    assert list(redis.values.values()) == [20]  # the tool-call step was already paid for
    assert not redis.active


def test_model_exception_outside_known_errors_still_ends_with_error_frame(app_client, redis):
    class Exploding:
        async def chat(self, messages, tools):
            raise KeyError("secret")

    with app_client(Exploding()) as client:
        events = turn(client, "Có quán nào gần đây?")
    assert events == [("error", {"code": "AI_UNAVAILABLE"})]
    assert not redis.active
