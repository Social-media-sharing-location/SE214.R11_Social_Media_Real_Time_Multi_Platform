"""Caller-scoped feed candidates from stored taste and visible friend reviews."""

from typing import Literal, TypedDict

from app.client.recommendation_inputs import PlaceInput, PlaceInputSource, PlaceReview, RelationshipSource
from app.recommendations.friends_reviews import review_recency, visible_positive_friend_reviews
from app.recommendations.place_profiles import PlaceProfiles, public_reviews
from app.recommendations.scoring import RankInput, extract_features, score
from app.recommendations.store import RecommendationStore
from app.taste.service import TasteProfileService

Reason = Literal["TASTE", "FRIEND_RATED"]


class FeedPost(TypedDict):
    postId: str
    reason: Reason
    authorScore: int


def _item(review: PlaceReview, reason: Reason) -> FeedPost:
    return {"postId": review.review_id, "reason": reason, "authorScore": review.author_score}


class FeedPosts:
    def __init__(
        self,
        catalog: PlaceInputSource,
        relationships: RelationshipSource,
        taste: TasteProfileService,
        profiles: PlaceProfiles,
        store: RecommendationStore,
    ) -> None:
        self._catalog = catalog
        self._relationships = relationships
        self._taste = taste
        self._profiles = profiles
        self._store = store

    def for_viewer(self, viewer_id: str, limit: int) -> list[FeedPost]:
        relationships = self._relationships.relationships(viewer_id)
        blocked = relationships.blocked_ids
        friends = relationships.friend_ids - blocked - {viewer_id}
        snapshot = self._taste.snapshot(viewer_id, refresh_analysis=False)
        taste = snapshot.ranking_taste()
        if not friends and not (taste.aspects or taste.vector):
            return []

        places = [place for place in self._catalog.places() if place.is_active()]
        friend_reviews = {
            review.review_id: review
            for _, review, _ in visible_positive_friend_reviews(self._catalog, viewer_id, places, friends)
        }
        friend_items = sorted(friend_reviews.values(), key=review_recency, reverse=True)
        if not (taste.aspects or taste.vector):
            return [_item(review, "FRIEND_RATED") for review in friend_items[:limit]]

        excluded = snapshot.reviewed_place_ids | self._store.dismissed(viewer_id)
        candidates: list[tuple[PlaceInput, list[PlaceReview]]] = []
        for place in places:
            if place.place_id in excluded:
                continue
            reviews = [
                review
                for review in public_reviews(place, blocked | {viewer_id})
                if review.author_id
                and review.author_id.strip()
                and 4 <= review.author_score <= 5
                and review.review_id not in friend_reviews
            ]
            if reviews:
                candidates.append((place, reviews))
        profiles = self._profiles.stored_profiles([place for place, _ in candidates], blocked)
        matched = {}
        for place, reviews in candidates:
            profile = profiles.get(place.place_id)
            if profile is None:
                continue
            features = extract_features(
                RankInput(place.place_id, place.category_id, place.rating, place.review_count, profile), taste
            )
            if features.semantic > 0 or features.aspect > 0:
                relevance = score(features).total
                for review in sorted(reviews, key=review_recency, reverse=True)[:2]:
                    matched[review.review_id] = (relevance, review)
        taste_items = sorted(matched.values(), key=lambda row: (row[0], review_recency(row[1])), reverse=True)

        # Give both sources space in the bounded response, returning unused capacity to the other source.
        friend_count = min(len(friend_items), max((limit + 1) // 2, limit - len(taste_items)))
        return [
            *(_item(review, "FRIEND_RATED") for review in friend_items[:friend_count]),
            *(_item(review, "TASTE") for _, review in taste_items[: limit - friend_count]),
        ]
