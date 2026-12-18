"""Caller-scoped aggregation of positive friend reviews from the published catalog."""

from collections.abc import Iterator
from dataclasses import dataclass
from datetime import datetime
from typing import Any

from app.client.recommendation_inputs import PlaceInput, PlaceInputSource, PlaceReview, RelationshipSource


def review_recency(review: PlaceReview) -> tuple[datetime, str]:
    return review.published_at, review.review_id


def visible_positive_friend_reviews(
    catalog: PlaceInputSource, viewer_id: str, places: list[PlaceInput], friends: set[str]
) -> Iterator[tuple[PlaceInput, PlaceReview, str]]:
    if not friends:
        return
    candidates = [
        (place, review)
        for place in places
        for review in place.reviews
        if 4 <= review.author_score <= 5
        and (review.visibility == "FRIENDS" or (review.visibility == "PUBLIC" and review.author_id in friends))
    ]
    # BR-09: anonymous FRIENDS rows require the viewer-aware author lookup.
    friend_review_ids = [review.review_id for _, review in candidates if review.visibility == "FRIENDS"]
    visible_authors = catalog.visible_friend_review_authors(viewer_id, friend_review_ids) if friend_review_ids else {}
    for place, review in candidates:
        author = visible_authors.get(review.review_id) if review.visibility == "FRIENDS" else review.author_id
        if author is not None and author in friends:
            yield place, review, author


@dataclass
class _PlaceReviews:
    place: PlaceInput
    count: int
    average: float
    latest: PlaceReview
    author_name: str | None

    def payload(self) -> dict[str, Any]:
        place = self.place
        preview = {"reviewId": self.latest.review_id, "text": " ".join((self.latest.content or "").split())[:200]}
        if self.author_name:
            preview["authorName"] = self.author_name
        return {
            "placeId": place.place_id,
            "name": place.name,
            "categoryId": place.category_id,
            "address": place.address,
            "priceLevel": place.price_level,
            "rating": place.rating,
            "reviewCount": place.review_count,
            "friendReviews": {
                "count": self.count,
                "averageRating": round(self.average, 2),
                "latestReviewAt": self.latest.published_at.isoformat(),
            },
            "latestReview": preview,
        }


class FriendsReviews:
    def __init__(self, catalog: PlaceInputSource, relationships: RelationshipSource) -> None:
        self._catalog = catalog
        self._relationships = relationships

    def for_viewer(self, viewer_id: str, category_id: str | None, limit: int) -> dict[str, Any]:
        relationships = self._relationships.relationships(viewer_id)
        friends = relationships.friend_ids - relationships.blocked_ids - {viewer_id}
        if not friends:
            return {"items": [], "hasFriends": False}

        places = [
            place
            for place in self._catalog.places()
            if place.is_active() and (category_id is None or place.category_id == category_id)
        ]
        by_place: dict[str, dict[str, PlaceReview]] = {}
        for place, review, author in visible_positive_friend_reviews(self._catalog, viewer_id, places, friends):
            latest_by_friend = by_place.setdefault(place.place_id, {})
            previous = latest_by_friend.get(author)
            if previous is None or review_recency(review) > review_recency(previous):
                latest_by_friend[author] = review

        summaries = []
        for place in places:
            if latest_by_friend := by_place.get(place.place_id):
                author, latest = max(latest_by_friend.items(), key=lambda item: review_recency(item[1]))
                count = len(latest_by_friend)
                average = sum(review.author_score for review in latest_by_friend.values()) / count
                name = relationships.friend_names.get(author, "").strip()
                summaries.append(_PlaceReviews(place, count, average, latest, name or None))

        summaries.sort(key=lambda row: (row.count, row.average, row.latest.published_at), reverse=True)
        return {"items": [row.payload() for row in summaries[:limit]], "hasFriends": True}
