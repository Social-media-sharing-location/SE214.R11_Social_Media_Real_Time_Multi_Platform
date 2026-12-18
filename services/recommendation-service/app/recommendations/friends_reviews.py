"""Caller-scoped aggregation of positive friend reviews from the published catalog."""

from dataclasses import dataclass
from datetime import datetime
from typing import Any

from app.client.recommendation_inputs import PlaceInput, PlaceInputSource, PlaceReview, RelationshipSource


def _recency(review: PlaceReview) -> tuple[datetime, str]:
    return review.published_at, review.review_id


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

        candidates = []
        friend_review_ids = []
        for place in self._catalog.places():
            if not place.is_active() or (category_id is not None and place.category_id != category_id):
                continue
            # The catalog supplies published reviews. BR-09 requires a viewer-aware read for FRIENDS authors.
            reviews = [
                review
                for review in place.reviews
                if 4 <= review.author_score <= 5
                and (review.visibility == "FRIENDS" or (review.visibility == "PUBLIC" and review.author_id in friends))
            ]
            if reviews:
                candidates.append((place, reviews))
                friend_review_ids.extend(review.review_id for review in reviews if review.visibility == "FRIENDS")
        visible_authors = (
            self._catalog.visible_friend_review_authors(viewer_id, friend_review_ids) if friend_review_ids else {}
        )

        summaries = []
        for place, reviews in candidates:
            latest_by_friend: dict[str, PlaceReview] = {}
            for review in reviews:
                author = visible_authors.get(review.review_id) if review.visibility == "FRIENDS" else review.author_id
                if author is None or author not in friends:
                    continue
                previous = latest_by_friend.get(author)
                if previous is None or _recency(review) > _recency(previous):
                    latest_by_friend[author] = review
            if latest_by_friend:
                author, latest = max(latest_by_friend.items(), key=lambda item: _recency(item[1]))
                count = len(latest_by_friend)
                average = sum(review.author_score for review in latest_by_friend.values()) / count
                name = relationships.friend_names.get(author, "").strip()
                summaries.append(_PlaceReviews(place, count, average, latest, name or None))

        summaries.sort(key=lambda row: (row.count, row.average, row.latest.published_at), reverse=True)
        return {"items": [row.payload() for row in summaries[:limit]], "hasFriends": True}
