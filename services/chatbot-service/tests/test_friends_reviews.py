import json

import httpx
import pytest

from app.llm.fake import FakeChat
from tests.helpers import answer, final_text, tool, turn

QUESTION = "bạn bè mình review quán nào ngon"
URL = "/internal/recommendations/friends-reviews"


@pytest.fixture
def friends_response(services, monkeypatch):
    def respond(data, *, status=200):
        def handle(request):
            services.calls.append(request)
            assert request.url.path == URL
            return httpx.Response(status, json={"data": data})

        monkeypatch.setattr(services, "handle", handle)

    return respond


@pytest.fixture
def reviewed_place():
    return {
        "placeId": "cafe-a",
        "name": "Mây",
        "rating": 4.3,
        "reviewCount": 12,
        "friendReviews": {"count": 2, "averageRating": 4.5, "latestReviewAt": "2026-11-21T00:00:00+00:00"},
        "latestReview": {"reviewId": "review-a", "text": "Cà phê ngon", "authorName": "Nguyễn An"},
    }


def test_friends_reviews_shows_cards_and_grounded_count(app_client, services, friends_response, reviewed_place):
    friends_response({"items": [reviewed_place], "hasFriends": True})
    prose = "[Mây](/places/cafe-a) được 2 người bạn đánh giá cao."
    model = FakeChat([tool("friends_reviews", {}), answer(prose)])
    with app_client(model) as client:
        events = turn(client, QUESTION)

    assert final_text(events) == prose
    card = next(payload["places"][0] for event, payload in events if event == "places")
    assert (card["placeId"], card["reviewCount"], card["friendReviews"]["count"]) == ("cafe-a", 12, 2)
    (request,) = services.calls
    assert request.headers["X-User-Id"] == "viewer"
    assert "areaId" not in request.url.params
    messages, specs = model.requests[0]
    assert any(spec.name == "friends_reviews" for spec in specs)
    assert "friends_reviews" in messages[0].text
    tool_text = model.requests[1][0][-1].text
    assert json.loads(tool_text)["reviews"] == [{"text": "Cà phê ngon", "placeId": "cafe-a"}]
    assert "Nguyễn An" not in tool_text and "Nguyễn An" not in json.dumps(card, ensure_ascii=False)


def test_friends_reviews_attribution_uses_visible_author(app_client, friends_response, reviewed_place):
    friends_response({"items": [reviewed_place], "hasFriends": True})
    model = FakeChat([tool("friends_reviews", {"categoryId": "cafe"}), answer("Review do người khác viết.")])
    with app_client(model) as client:
        events = turn(client, "Ai viết review Cà phê ngon của bạn bè mình?")

    assert final_text(events) == "Review này do Nguyễn An viết."


@pytest.mark.parametrize(
    ("has_friends", "reason", "prose"),
    [
        (False, "NO_FRIENDS", "Bạn chưa có bạn bè để xem đánh giá."),
        (True, "NO_FRIEND_REVIEWS", "Bạn bè của bạn chưa có đánh giá phù hợp."),
    ],
)
def test_friends_reviews_question_explains_empty_result(app_client, friends_response, has_friends, reason, prose):
    friends_response({"items": [], "hasFriends": has_friends})
    model = FakeChat([tool("friends_reviews", {}), answer(prose)])
    with app_client(model) as client:
        events = turn(client, QUESTION)

    assert final_text(events) == prose
    assert json.loads(model.requests[1][0][-1].text)["emptyReason"] == reason


def test_friends_reviews_dependency_failure_becomes_normal_tool_error(app_client, friends_response):
    friends_response(None, status=503)
    prose = "Hiện mình chưa xem được đánh giá của bạn bè."
    model = FakeChat([tool("friends_reviews", {}), answer(prose)])
    with app_client(model) as client:
        events = turn(client, QUESTION)

    assert final_text(events) == prose
    assert json.loads(model.requests[1][0][-1].text) == {"error": "TOOL_DATA_UNAVAILABLE"}
