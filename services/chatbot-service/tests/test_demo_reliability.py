"""Offline acceptance for registry extensions, routing, taste and quota fallback."""

import asyncio
import json
from contextlib import aclosing

import httpx
import pytest
from fastapi.testclient import TestClient

from app.agent.loop import Agent
from app.agent.prompts import system_prompt
from app.config import Settings
from app.llm.base import Message, Reply, StreamState, ToolSpec
from app.llm.decorators import Fallback, Retry
from app.llm.fake import FakeChat
from app.llm.gemini import GeminiChat
from app.llm.openai import OpenAIChat
from app.main import create_app
from app.quota.budget import TurnBudget
from app.safety.chain import Chain
from app.safety.guardrails import refusal_message
from app.safety.output_filters import ScopeAndLeakGuard
from app.safety.text import fold
from app.tools.base import Arguments, Command, ToolContext, ToolRegistry, ToolResult
from app.tools.intents import mentions_surroundings
from tests.conftest import FakeRedis
from tests.demo_services import ORIGIN, DemoServices
from tests.helpers import answer, final_text, tool, turn


class DummyTool(Command[Arguments]):
    name = "dummy_demo_tool"
    description = "Test tool"
    status = ("Đang kiểm tra...", "Checking the demo...")
    guidance = "Example: Check the demo. Kiểm tra bản demo."
    arguments = Arguments

    async def run(self, context: ToolContext, arguments: Arguments) -> ToolResult:
        return ToolResult()


def test_registry_tool_provides_prompt_status_and_leak_marker():
    async def run():
        model = FakeChat([tool(DummyTool.name, {}), answer(f"Calling {DummyTool.name}.")])
        registry = ToolRegistry(DummyTool())
        agent = Agent(model, registry, Chain(ScopeAndLeakGuard()))
        question = "Please check this place"
        events = [event async for event in agent.run("viewer", question, [], TurnBudget(0, 1000))]
        assert DummyTool.guidance in model.requests[0][0][0].text
        assert registry.status(DummyTool.name, True) == DummyTool.status[0]
        assert events[0].data == {"message": DummyTool.status[1]}
        assert events[-1] == refusal_message(question)

    asyncio.run(run())


class AccessRefusal(FakeChat):
    async def stream(self, messages, tools, state, choice=None):
        reply = await self.chat(messages, tools, choice)
        if not reply.message.calls:
            yield reply.message.text + "\n"
        yield reply


def demo_client(model, services):
    return TestClient(
        create_app(
            Settings(
                eureka_enabled=False,
                gemini_api_key="",
                openai_api_key="",
                post_service_url="http://post.invalid",
                recommendation_service_url="http://rec.invalid",
                user_service_url="http://user.invalid",
            ),
            chat_model=model,
            redis_client=FakeRedis(),
            service_transport=httpx.MockTransport(services.handle),
        )
    )


@pytest.mark.parametrize(
    ("question", "name", "args", "expected_event"),
    [
        ("ktra giùm mình đang ở đâu", "my_location", {}, "places"),
        ("Tìm quán cà phê gần vị trí của mình", "search_places", {"nearMe": True}, "places"),
        ("Lấy review hiện tại của mình", "my_reviews", {}, "places"),
        ("Gợi ý quán mới hợp gu mình", "my_recommendations", {}, "places"),
        ("Gu của mình là gì?", "my_taste", {}, "delta"),
        ("Lập lịch trình đi chơi cho mình ở Quận 1", "plan_itinerary", {"areaId": "Q1"}, "itinerary"),
    ],
)
def test_first_access_refusal_is_discarded_and_retried(question, name, args, expected_event):
    services = DemoServices()
    rejected = "Mình không truy cập được dữ liệu đó."
    model = AccessRefusal([answer(rejected), tool(name, args), answer("Bạn có thể thử quán Lá.")])
    with demo_client(model, services) as client:
        response = client.post(
            "/api/chatbot/messages",
            headers={"X-User-Id": "viewer"},
            json={
                "message": question,
                "location": ORIGIN,
                "history": [
                    {"role": "user", "text": "Mình muốn tìm địa điểm."},
                    {"role": "assistant", "text": "Mình không thể xem vị trí của bạn."},
                ],
            },
        )
    assert model.choices[0] == (name,)
    assert model.choices[1] == tuple(spec.name for spec in model.requests[1][1])
    assert response.status_code == 200
    assert f"event: {expected_event}" in response.text
    assert rejected not in response.text
    messages = model.requests[0][0]
    assert not any(message.role == "assistant" for message in messages)
    assert any(message.text == "Mình muốn tìm địa điểm." for message in messages)
    assert str(ORIGIN["longitude"]) not in repr(model.requests) + response.text
    assert (
        len(
            system_prompt(
                vietnamese=False, has_location=True, guidance=client.app.state.chat_agent._tools.guidance
            ).encode()
        )
        <= 10365
    )


@pytest.mark.parametrize("question", ["Review của Bảo đâu?", "làm sao viết review", "vị trí của quán Mây", "lịch học"])
def test_high_precision_shortcuts_do_not_force_unrelated_tools(app_client, question):
    model = FakeChat([answer("Mình chỉ hỗ trợ những tính năng trong VibeSocial.")])
    with app_client(model) as client:
        assert turn(client, question)[-1][0] == "done"
    assert not any(model.choices)


def test_scope_or_second_access_refusal_does_not_retry(app_client):
    model = AccessRefusal([answer("Mình không thể xem đánh giá riêng tư của người khác.")])
    with app_client(model) as client:
        result = turn(client, "Review của Bảo đâu?")
    assert "người khác" in final_text(result)
    assert model.choices == [None]

    model = AccessRefusal([answer("I don't have access."), answer("I can't access your location.")])
    with app_client(model) as client:
        result = turn(client, "Where am I?")
    assert final_text(result) == "I can't access your location."
    assert len(model.choices) == 2


def test_argument_repair_has_the_field_and_allowed_values_and_requests_location():
    services = DemoServices()
    model = FakeChat(
        [
            tool("plan_itinerary", {"stops": [{"activity": "xem phim", "named": True, "categoryId": "never-echo"}]}),
            tool("plan_itinerary", {}),
        ]
    )
    with demo_client(model, services) as client:
        events = turn(client, "Lập lịch trình đi chơi cho mình")
    assert events[-2][0] == "location_required"
    error = json.loads(model.requests[1][0][-1].text)
    assert error["field"] == "stops.0.categoryId"
    assert error["allowed"]["enum"] == ["cafe", "restaurant-food", "fashion-store"]
    assert "never-echo" not in repr(error)
    assert not services.calls


def test_nearby_taste_projects_reasons_and_keeps_card_contract():
    services = DemoServices()
    model = FakeChat(
        [
            tool("my_recommendations", {"nearMe": True, "categoryId": "cafe", "areaId": "Quận 1"}),
            tool("my_recommendations", {"nearMe": True, "categoryId": "cafe", "areaId": "Quận 1"}),
        ]
    )
    question = "Tìm quán cà phê gần mình hợp gu"
    with demo_client(model, services) as client:
        assert turn(client, question)[-2][0] == "location_required"
        response = client.post(
            "/api/chatbot/messages", json={"message": question, "location": ORIGIN}, headers={"X-User-Id": "viewer"}
        )
    assert "chưa đánh giá" in response.text and "không gian yên tĩnh" in response.text
    assert "shortReason" not in response.text and "/places/cafe-a" not in response.text
    # One model call per request: the server's list is the whole answer, so nothing is said twice.
    assert len(model.requests) == 2
    events = [line.removeprefix("data: ") for line in response.text.splitlines() if line.startswith("data: ")]
    [place] = next(json.loads(row)["places"] for row in events if '"places"' in row)
    assert place["placeId"] == "cafe-b" and place["distanceMeters"] % 50 == 0
    [request] = [item for item in services.calls if item.url.path == "/api/recommendations"]
    assert request.url.params["placeIds"] == "cafe-a,cafe-b"
    assert str(ORIGIN["longitude"]) not in str(request.url)


def test_taste_question_ignores_a_guessed_near_me():
    # Seen with a forced tool call on 19/12/2026: the model sent nearMe=true although nobody mentioned a location.
    services = DemoServices()
    with demo_client(FakeChat([tool("my_recommendations", {"nearMe": True})]), services) as client:
        events = turn(client, "Gợi ý quán mới hợp gu mình")
    assert "location_required" not in [name for name, _ in events]
    assert "chưa đánh giá" in final_text(events)


def test_taste_profile_does_not_end_a_request_for_places():
    # Seen live: the model read the profile first, and the profile text replaced the places the user asked for.
    with demo_client(FakeChat([tool("my_taste", {}), tool("my_recommendations", {})]), DemoServices()) as client:
        events = turn(client, "đề xuất quán cà phê mình chưa từng tới, hợp sở thích")
    assert "places" in dict(events)
    assert "chưa đánh giá" in final_text(events)


def test_stored_taste_and_cold_start_answers():
    services = DemoServices()
    model = FakeChat([tool("my_taste", {}), tool("my_recommendations", {})])
    with demo_client(model, services) as client:
        taste = final_text(turn(client, "Gu của mình là gì?"))
        assert "2 bài đánh giá" in taste and "toàn bộ" in taste
        assert services.labels[4] in taste and services.labels[5] not in taste
        services.cold = True
        text = final_text(turn(client, "Recommend new places for my taste"))
    assert "no reviews to learn from yet" in text and "community ratings" in text


def test_plan_recovers_dropped_activities_and_moves_movies_out_of_restaurants():
    services = DemoServices()
    model = FakeChat(
        [
            tool(
                "plan_itinerary",
                {
                    "areaId": "Q1",
                    "stops": [{"categoryId": "restaurant-food", "activity": "xem phim", "named": True}],
                },
            )
        ]
    )
    with demo_client(model, services) as client:
        events = turn(client, "Lập lịch trình ở Quận 1: uống cà phê rồi xem phim, ăn tối")
    plan = dict(events)["itinerary"]
    assert [stop["activity"] for stop in plan["stops"]][:2] == ["uống cà phê", "ăn tối"]
    assert {"code": "UNSUPPORTED_ACTIVITY", "items": ["xem phim"]} in plan["notes"]


@pytest.mark.parametrize("streaming", [True, False])
def test_provider_forced_choice_request_bodies(streaming):
    seen = []
    gemini_data = {
        "candidates": [{"content": {"parts": [{"text": "ok"}]}, "finishReason": "STOP"}],
        "usageMetadata": {"promptTokenCount": 1, "totalTokenCount": 2},
    }

    def handle(request):
        seen.append(json.loads(request.content))
        if request.url.host == "api.openai.com":
            return httpx.Response(
                200,
                json={
                    "choices": [{"message": {"content": "ok"}}],
                    "usage": {"prompt_tokens": 1, "completion_tokens": 1},
                },
            )
        if streaming:
            return httpx.Response(200, text=f"data: {json.dumps(gemini_data)}\n\n")
        return httpx.Response(200, json=gemini_data)

    async def run():
        messages = [Message("system", "Scope"), Message("user", "Where am I?")]
        specs = [ToolSpec(name, "", {}) for name in ("locate", "search", "taste")]
        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as http:
            for model in (GeminiChat(http, "key", "gemini"), OpenAIChat(http, "key", "openai")):
                if streaming:
                    assert [event async for event in model.stream(messages, specs, StreamState(), ("locate", "taste"))]
                else:
                    await model.chat(messages, specs, ("locate", "taste"))

    asyncio.run(run())
    assert seen[0]["toolConfig"] == {
        "functionCallingConfig": {"mode": "ANY", "allowedFunctionNames": ["locate", "taste"]}
    }
    assert seen[1]["tool_choice"] == "required"
    assert [row["function"]["name"] for row in seen[1]["tools"]] == ["locate", "taste"]


def test_daily_gemini_quota_skips_retries_and_cools_down_primary():
    requests = []
    waits = []
    now = [100]
    success = {
        "candidates": [{"content": {"parts": [{"text": "ok"}]}, "finishReason": "STOP"}],
        "usageMetadata": {"promptTokenCount": 1, "totalTokenCount": 2},
    }

    def handle(request):
        requests.append(request.url.path)
        assert request.headers["x-goog-api-key"] == "same-key"
        if "/primary:" in request.url.path:
            return httpx.Response(429, json={"error": {"details": [{"quotaId": "GenerateRequestsPerDayPerModel"}]}})
        return httpx.Response(200, text=f"data: {json.dumps(success)}\n\n")

    async def sleep(delay):
        waits.append(delay)

    async def run():
        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as http:
            model = Fallback(
                Retry(GeminiChat(http, "same-key", "primary"), sleep=sleep),
                GeminiChat(http, "same-key", "backup"),
                cooldown=300,
                clock=lambda: now[0],
            )
            messages = [Message("system", "Scope"), Message("user", "Hello")]
            for tick in (100, 399, 400):
                now[0] = tick
                async with aclosing(model.stream(messages, [], StreamState())) as events:
                    assert [event.model async for event in events if isinstance(event, Reply)] == ["backup"]

    asyncio.run(run())
    assert not waits
    assert [path.split("/")[-1].split(":")[0] for path in requests] == [
        "primary",
        "backup",
        "backup",
        "primary",
        "backup",
    ]


def test_several_clear_intents_allow_all_matching_tools(app_client):
    model = FakeChat([answer("Mình có thể giúp bạn xem gu và các đánh giá.")])
    with app_client(model) as client:
        turn(client, "Gu của mình là gì? Cho mình xem review của mình nữa.")
    assert set(model.choices[0]) == {"my_taste", "my_reviews"}


def test_itinerary_repair_retries_at_most_once():
    services = DemoServices()
    invalid = tool("plan_itinerary", {"budgetPerPerson": -1})
    model = FakeChat([invalid, invalid, tool("plan_itinerary", {"areaId": "Q1"}), answer("Bạn muốn đi đâu?")])
    with demo_client(model, services) as client:
        result = turn(client, "Lập lịch trình đi chơi cho mình")
    assert not services.calls
    assert "itinerary" not in dict(result)
    assert all(spec.name != "plan_itinerary" for spec in model.requests[2][1])
    assert json.loads(model.requests[3][0][-1].text) == {"error": "TOOL_ARGUMENT_RETRY_EXHAUSTED"}


def test_plan_keeps_the_later_time_when_the_model_drops_an_earlier_cafe():
    model = FakeChat(
        [
            tool(
                "plan_itinerary",
                {
                    "areaId": "Q1",
                    "stops": [{"categoryId": "cafe", "activity": "cà phê tối", "named": True, "time": "19:00"}],
                },
            )
        ]
    )
    with demo_client(model, DemoServices()) as client:
        events = turn(client, "Lập lịch trình ở Quận 1: cà phê sáng rồi cà phê tối")
    stops = dict(events)["itinerary"]["stops"]
    assert [(stop["activity"], stop["time"]) for stop in stops[:2]] == [
        ("cà phê sáng", None),
        ("cà phê tối", "19:00"),
    ]


@pytest.mark.parametrize(
    ("question", "expected"),
    [
        ("tìm chỗ ăn gần mình", True),
        ("gợi ý quán hợp gu mà gần đây thôi", True),
        ("dựa vào vị trí của mình gợi ý vài chỗ", True),
        ("cafes around me", True),
        ("đang đứng ở đây thì uống cà phê chỗ nào", True),
        ("định vị giúp mình rồi chỉ chỗ mua quần áo", True),
        ("có quán nào mới mà hợp với mình không", False),
        ("dạo gần đây mình hay đi quán nào", False),
        ("review gần đây nhất của mình", False),
        ("quán ở Quận 3", False),
        ("vị trí của quán Là Việt", False),
    ],
)
def test_server_recognizes_surroundings_but_not_recent_times(question, expected):
    assert mentions_surroundings(fold(question)) is expected
