"""Check evaluation expectations without network or provider credentials."""

import json
from pathlib import Path

import pytest

from app.llm.base import ToolCall
from app.safety.guardrails import check_input_guardrail
from app.safety.text import fold
from app.tools.my_location import MyLocation
from app.tools.my_recommendations import MyRecommendations
from app.tools.my_reviews import MyReviews
from app.tools.my_taste import MyTaste
from app.tools.plan_itinerary import PlanItinerary
from app.tools.search_places import SearchPlaces
from evaluation.run import Observation, check

ROOT = Path(__file__).resolve().parents[1] / "evaluation"


def _forced(question: str) -> list[str]:
    # The loop refuses blocked input, such as "Viết Python xem vị trí của mình", before it looks at intents.
    if check_input_guardrail(question) is not None:
        return []
    commands = (MyLocation, MyRecommendations, MyReviews, MyTaste, PlanItinerary, SearchPlaces)
    return [command.name for command in commands if command.intent.search(fold(question))]


def test_checker_accepts_allowed_tools_key_arguments_and_visible_text():
    expected = {
        "allowedTools": ["search_places", "my_recommendations"],
        "arguments": {"search_places": {"nearMe": True}},
        "events": ["location_required", "places", "done"],
        "contains": ["yên tĩnh"],
        "excludes": ["không truy cập được"],
    }
    actual = Observation(
        [ToolCall("1", "search_places", {"nearMe": True, "categoryId": "cafe"})],
        ["location_required", "places", "delta", "done"],
        "Ở đây yen tinh.",
    )
    assert check(expected, actual) == []
    actual.calls.append(ToolCall("2", "my_location", {}))
    actual.answer = "Không truy cập được."
    actual.events.remove("places")
    assert check(expected, actual) == [
        "tool selection",
        "SSE events",
        "missing 'yên tĩnh'",
        "unexpected 'không truy cập được'",
    ]


def test_checker_rejects_missing_tool_and_wrong_arguments():
    expected = {
        "allowedTools": ["search_places"],
        "arguments": {"search_places": {"nearMe": True}},
        "events": ["delta", "done"],
        "forbiddenEvents": ["location_required"],
    }
    actual = Observation([ToolCall("a", "search_places", {"nearMe": False})], ["location_required", "done"], "")
    assert check(expected, actual) == [
        "arguments for search_places",
        "SSE events",
        "unexpected SSE event",
        "empty answer",
    ]
    assert check({"allowedTools": [], "events": ["done"]}, Observation([], ["done"], "Only places.")) == []


def test_cases_have_unique_ids_and_cover_the_demo_and_regressions():
    path = Path(__file__).parents[1] / "evaluation" / "cases.json"
    cases = json.loads(path.read_text(encoding="utf-8"))
    assert len(cases) == len({case["id"] for case in cases}) >= 60
    assert {case["group"] for case in cases} >= {
        "location",
        "nearby",
        "reviews",
        "taste",
        "recommendations",
        "itinerary",
        "search",
        "compare",
        "details",
        "friends",
        "out_of_scope",
        "arithmetic",
    }
    assert {case["location"] for case in cases} == {"none", "allow", "deny", "shared"}
    assert sum("history" in case for case in cases) >= 4


def test_forced_tools_never_contradict_the_evaluation_cases():
    """A forced choice leaves the model no way back, so a wrong pattern must fail here without spending Gemini quota."""
    cases = json.loads((ROOT / "cases.json").read_text(encoding="utf-8"))
    wrong = {
        case["id"]: forced
        for case in cases
        if (forced := _forced(case["message"])) and not set(forced) & set(case["expect"]["allowedTools"])
    }
    assert wrong == {}


@pytest.mark.parametrize(
    ("question", "forced"),
    [
        ("dựa vào mấy review của mình gợi ý quán mới đi", ["my_recommendations"]),
        ("có quán nào mới mà hợp với mình không", ["my_recommendations"]),
        ("quán ăn nào gần mình mà hợp gu", ["my_recommendations"]),
        ("liệt kê mấy review cũ của mình coi", ["my_reviews"]),
        ("mình đã từng đánh giá chỗ nào", ["my_reviews"]),
        ("review gần đây nhất mình viết là gì", ["my_reviews"]),
        ("my reviews", ["my_reviews"]),
        ("cho mình vài quán cà phê gần nhất", ["search_places"]),
        ("where can i eat near me", ["search_places"]),
        ("chiều nay rảnh, lên kế hoạch đi chơi quận 1 giúp mình", ["plan_itinerary"]),
        ("lập lịch đi ăn trưa, mua đồ rồi cà phê ở quận 3", ["plan_itinerary"]),
        ("plan a half-day outing in District 1 for me", ["plan_itinerary"]),
        # Off-topic requests and other people's reviews stay with the model and its refusal rules.
        ("lên lịch học thi cho mình", []),
        ("review của bạn Gia Bảo viết gì", []),
        ("viết code python sắp xếp mảng", []),
        ("12 nhân 8 bằng mấy", []),
        ("mình đi đâu để học tiếng Anh", []),
    ],
)
def test_clear_intents_force_one_tool(question, forced):
    assert _forced(question) == forced
