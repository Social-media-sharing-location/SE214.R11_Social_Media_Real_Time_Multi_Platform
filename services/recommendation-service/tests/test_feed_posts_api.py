# ruff: noqa: F811 - pytest fixtures are imported by name and reused as parameters.
from datetime import timedelta

from app.client.post_service import ReviewTasteInput
from app.client.recommendation_inputs import RecommendationInputUnavailableError, Relationships
from app.recommendations.domain import Aspect, PlaceProfile
from app.recommendations.place_profiles import _fingerprint
from app.recommendations.store import CachedProfile, Interaction, RecommendationStore
from tests.test_recommendation_api import NOW, RATES, _place, _review, _script, harness  # noqa: F401

URL = "/internal/recommendations/feed-posts"
HEADERS = {"X-User-Id": "viewer"}


def test_feed_matches_stored_taste_and_prefers_visible_friend_reviews_without_ai(harness):
    own_review = _review("mine", "Quiet cafe", attribute="quiet", author="viewer")
    own_input = _script(harness, own_review, "quiet", (1, 0))
    harness.taste.returns("viewer", ReviewTasteInput(reviews=[own_input], selection_rates=RATES))
    harness.relationships.by_user["viewer"] = Relationships(friend_ids={"friend"}, blocked_ids=set())
    newest = _review("stranger-new", author_score=4).model_copy(update={"published_at": NOW + timedelta(days=1)})
    matching = _place(
        "match",
        newest,
        _review("stranger-old"),
        _review("extra").model_copy(update={"published_at": NOW - timedelta(days=1)}),
        _review("friend-public", author="friend"),
        _review("weak", author_score=3),
    )
    visited = _place(own_input.place_id, _review("at-visited-place"))
    dismissed = _place("dismissed", _review("at-dismissed-place"))
    mismatch = _place("mismatch", _review("no-taste-match"), category="restaurant-food")
    harness.places.rows = [
        matching,
        visited,
        dismissed,
        mismatch,
        _place("unmatched", _review("no-stored-profile", "Unanalyzed review")),
        _place("friends", _review("friend-visible", visibility="FRIENDS", author_score=4)),
    ]
    harness.places.visible_friends = {"viewer": {"friend-visible": "friend"}}
    store = RecommendationStore(harness.sessions)
    store.save_profiles(
        {
            place.place_id: CachedProfile(_fingerprint(place), PlaceProfile({"quiet": Aspect(None, 0, 1, 5)}), True)
            for place in (matching, visited, dismissed)
        }
        | {
            mismatch.place_id: CachedProfile(
                _fingerprint(mismatch), PlaceProfile({"food": Aspect(None, 0, 1, 5)}), True
            )
        },
        NOW,
    )
    store.dismiss("viewer", Interaction("dismissed", "dismiss", None), NOW, "default", None)

    response = harness.client.get(URL, headers=HEADERS)

    assert response.status_code == 200
    assert response.headers["Cache-Control"] == "private, no-store"
    assert response.json() == {
        "items": [
            {"postId": "friend-visible", "reason": "FRIEND_RATED", "authorScore": 4},
            {"postId": "friend-public", "reason": "FRIEND_RATED", "authorScore": 5},
            {"postId": "stranger-new", "reason": "TASTE", "authorScore": 4},
            {"postId": "stranger-old", "reason": "TASTE", "authorScore": 5},
        ]
    }
    assert harness.extractor.calls == 0
    assert harness.embeddings.received_texts == []


def test_feed_cold_start_excludes_unapproved_private_blocked_and_own_reviews(harness):
    harness.relationships.by_user["cold"] = Relationships(
        friend_ids={"friend", "outbound", "inbound"}, blocked_ids={"outbound", "inbound"}
    )
    harness.places.rows = [
        _place(
            "cafe",
            _review("stranger"),
            _review("own", author="cold"),
            _review("private", author="friend", visibility="PRIVATE"),
            _review("hidden", author="friend", visibility="FRIENDS"),
            _review("blocked-public", author="outbound"),
            _review("blocked-friends", visibility="FRIENDS"),
            _review("allowed", author="friend"),
        )
    ]
    harness.places.visible_friends = {"cold": {"blocked-friends": "inbound"}}
    assert harness.client.get(URL).status_code == 401
    assert harness.client.get(URL, headers={"X-User-Id": "cold"}).json() == {
        "items": [{"postId": "allowed", "reason": "FRIEND_RATED", "authorScore": 5}]
    }


def test_feed_dependency_failure_returns_private_503(harness, monkeypatch):
    def unavailable(_):
        raise RecommendationInputUnavailableError()

    monkeypatch.setattr(harness.relationships, "relationships", unavailable)
    response = harness.client.get(URL, headers={"X-User-Id": "cold"})
    assert response.status_code == 503
    assert response.headers["Cache-Control"] == "private, no-store"
