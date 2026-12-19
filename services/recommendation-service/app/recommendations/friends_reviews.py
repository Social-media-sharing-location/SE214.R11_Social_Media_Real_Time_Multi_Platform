"""Select the positive friend reviews a viewer may see in the published catalog."""

from collections.abc import Iterator
from datetime import datetime

from app.client.recommendation_inputs import PlaceInput, PlaceInputSource, PlaceReview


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
