"""Check the client and tool boundaries before the SSE API is added."""

import asyncio
import json
from contextlib import asynccontextmanager

import pytest

from app.llm.base import ToolCall


def execute(registry, name, arguments, caller="viewer"):
    async def run():
        async with asynccontextmanager(registry)() as tools:
            return await tools.execute(ToolCall(name, name, arguments), caller)

    return asyncio.run(run())


def test_search_resolves_area_and_forwards_caller(registry, services):
    result = execute(
        registry, "search_places", {"areaId": "Thủ Đức", "categoryId": "cafe", "attributeIds": ["quiet-space"]}
    )
    assert [request.url.path for request in services.calls] == ["/api/areas", "/api/places"]
    assert dict(services.calls[-1].url.params) == {
        "size": "6",
        "categoryId": "cafe",
        "areaIds": "hcm-thu-duc",
        "attributeIds": "quiet-space",
    }
    assert all(request.headers["x-user-id"] == "viewer" for request in services.calls)
    assert [place.place_id for place in result.places] == ["cafe-a"]


def test_personal_recommendations_forward_intent_without_review_preview(registry, services):
    result = execute(registry, "my_recommendations", {"intent": "study"}, caller="friend")
    request = services.calls[0]
    assert request.url.path == "/api/recommendations" and request.url.params["intent"] == "study"
    assert request.headers["x-user-id"] == "friend"
    assert [place.place_id for place in result.places] == ["cafe-b"]
    assert "Excluded private preview" not in result.model_text()


def test_comparison_uses_per_place_api_facts_without_fetching_reviews(registry, services):
    result = execute(registry, "compare_places", {"placeIds": ["cafe-a", "cafe-b"]})
    table = json.loads(result.model_text())["comparison"]
    assert [(row["placeId"], row["rating"], row["reviewCount"]) for row in table] == [
        ("cafe-a", 4.3, 12),
        ("cafe-b", 4.6, 24),
    ]
    assert table[0]["attributes"] == [
        {"attributeId": "quiet-space", "name": "Không gian yên tĩnh", "averageScore": 4.7}
    ]
    assert table[0]["aspects"] == [{"label": "Không gian", "praiseCount": 3, "complaintCount": 1}]
    assert all(not call.url.path.endswith("/posts") for call in services.calls)


@pytest.mark.parametrize(("caller", "can_see"), [("stranger", False), ("friend", True)])
def test_place_details_reads_author_only_when_visible(registry, services, caller, can_see):
    result = execute(registry, "place_details", {"placeId": "cafe-a"}, caller=caller)
    profile_reads = [call for call in services.calls if call.url.path == "/api/users/reviewer"]
    assert bool(profile_reads) is can_see
    assert all(call.headers["X-User-Id"] == caller for call in services.calls)
    assert "Nguyễn An" not in result.model_text()
