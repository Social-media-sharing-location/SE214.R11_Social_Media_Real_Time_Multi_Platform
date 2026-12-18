from datetime import timedelta

import pytest
from fastapi.testclient import TestClient

from app import migrations
from app.client.recommendation_inputs import RecommendationInputUnavailableError, Relationships
from app.main import create_app
from tests.test_recommendation_api import NOW, FakePlaces, FakeRelationships, _place, _review

URL = "/internal/recommendations/friends-reviews"
HEADERS = {"X-User-Id": "viewer"}


@pytest.fixture
def friends_api(settings, extractor, embeddings, monkeypatch):
    # This read-only endpoint needs no database. Exercise production wiring with fake upstreams.
    monkeypatch.setattr(migrations, "upgrade_to_head", lambda _: None)
    places, relationships = FakePlaces(), FakeRelationships()
    with TestClient(
        create_app(settings, ai=(extractor, embeddings), place_input=places, relationships=relationships)
    ) as client:
        yield client, places, relationships
    assert extractor.calls == 0


def test_friends_reviews_count_latest_positive_review_and_rank_places(friends_api):
    client, places, relationships = friends_api
    relationships.by_user["viewer"] = Relationships(friend_ids={"an", "binh"}, blocked_ids=set())
    latest = _review("latest", "Cà phê ngon", author="an", author_score=4).model_copy(
        update={"published_at": NOW + timedelta(days=1)}
    )
    places.rows = [
        _place("weak", _review("weak", author="an", author_score=3)),
        _place("stranger", _review("stranger", author="stranger")),
        _place("closed", latest, business_status="CLOSED"),
        _place("older", _review("older", author="an")),
        _place("lower", latest),
        _place("newer", latest.model_copy(update={"author_score": 5})),
        _place("best", _review("first", author="an"), latest, _review("second", author="binh")),
        _place("food", latest, category="restaurant-food"),
    ]

    assert client.get(URL, params={"viewerId": "viewer"}).status_code == 401
    response = client.get(URL, headers=HEADERS, params={"categoryId": "cafe", "viewerId": "stranger"})
    assert response.status_code == 200
    assert response.headers["Cache-Control"] == "private, no-store"
    items = response.json()["data"]["items"]
    assert [row["placeId"] for row in items] == ["best", "newer", "older", "lower"]
    assert items[0]["friendReviews"] == {
        "count": 2,
        "averageRating": 4.5,
        "latestReviewAt": latest.published_at.isoformat(),
    }
    assert items[0]["latestReview"] == {"reviewId": "latest", "text": "Cà phê ngon"}
    assert client.get(URL, headers=HEADERS, params={"limit": 1}).json()["data"]["items"] == items[:1]


def test_friends_reviews_hide_blocked_and_unapproved_authors_in_raw_json(friends_api):
    client, places, relationships = friends_api
    names = {"allowed": "Visible Name", "hidden": "Hidden Name", "outbound": "Outbound Name", "inbound": "Inbound Name"}
    relationships.by_user["viewer"] = Relationships(
        friend_ids=set(names), blocked_ids={"outbound", "inbound"}, friend_names=names
    )
    places.rows = [
        _place("visible-place", _review("visible-review", "Món ngon", visibility="FRIENDS")),
        _place("hidden-place", _review("hidden-review", "Hidden excerpt", author="hidden", visibility="FRIENDS")),
        _place("outbound-place", _review("outbound-review", "Outbound excerpt", author="outbound")),
        _place("inbound-place", _review("inbound-review", "Inbound excerpt", visibility="FRIENDS")),
        _place("private-place", _review("private-review", author="allowed", visibility="PRIVATE")),
    ]
    places.visible_friends = {
        "viewer": {"visible-review": "allowed", "inbound-review": "inbound"},
        "other": {"hidden-review": "hidden"},
    }

    response = client.get(URL, headers=HEADERS)
    assert response.status_code == 200
    items = response.json()["data"]["items"]
    assert [row["placeId"] for row in items] == ["visible-place"]
    assert items[0]["friendReviews"]["count"] == 1
    assert items[0]["latestReview"]["authorName"] == "Visible Name"
    assert "authorId" not in response.text
    assert all(value not in response.text.casefold() for value in ("hidden", "outbound", "inbound", "private-review"))


def test_friends_reviews_distinguish_empty_results(friends_api):
    client, _, relationships = friends_api
    assert client.get(URL, headers=HEADERS).json()["data"] == {"items": [], "hasFriends": False}
    relationships.by_user["viewer"] = Relationships(friend_ids={"an"}, blocked_ids=set())
    assert client.get(URL, headers=HEADERS).json()["data"] == {"items": [], "hasFriends": True}


@pytest.mark.parametrize("dependency", ["relationships", "places", "visible_friend_review_authors"])
def test_friends_reviews_dependency_failure_is_503(friends_api, monkeypatch, dependency):
    client, places, relationships = friends_api
    relationships.by_user["viewer"] = Relationships(friend_ids={"an"}, blocked_ids=set())
    places.rows = [_place("cafe", _review("friends-review", visibility="FRIENDS"))]

    def unavailable(*_args):
        raise RecommendationInputUnavailableError()

    monkeypatch.setattr(relationships if dependency == "relationships" else places, dependency, unavailable)
    response = client.get(URL, headers=HEADERS)
    assert response.status_code == 503
    assert response.headers["Cache-Control"] == "private, no-store"
