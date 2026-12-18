"""Read the authenticated caller's published place reviews.

Bước 1: Read bounded author pages and filter by score.
Bước 2: Resolve distinct places with bounded concurrency and apply catalog filters.
Bước 3: Attach attribute labels and project the review facts for the model.
"""

import asyncio
import json
from dataclasses import dataclass, field
from datetime import datetime
from typing import Annotated

from pydantic import Field, model_validator

from app.clients.models import CatalogPlace, CategoryId
from app.clients.post_service import PostService
from app.errors import DataUnavailableError
from app.safety.text import fold
from app.tools.base import Arguments, Command, PlaceFacts, ToolContext, ToolResult

_PAGE_SIZE = 50
_MAX_PAGES = 3
_MAX_CONCURRENT_READS = 6
Score = Annotated[int, Field(ge=1, le=5)]


class MyReviewsArguments(Arguments):
    category_id: CategoryId | None = Field(default=None, alias="categoryId")
    place_name: str | None = Field(default=None, alias="placeName", min_length=1, max_length=160)
    min_score: Score | None = Field(default=None, alias="minScore")
    max_score: Score | None = Field(default=None, alias="maxScore")
    limit: int = Field(default=5, ge=1, le=10)

    @model_validator(mode="after")
    def ordered_scores(self) -> "MyReviewsArguments":
        if self.min_score is not None and self.max_score is not None and self.min_score > self.max_score:
            raise ValueError("minScore must be at most maxScore")
        return self


@dataclass(frozen=True)
class OwnReview:
    place_id: str
    place_name: str | None
    score: int | None
    created_at: datetime
    text: str
    attribute_labels: list[str]


@dataclass
class MyReviewsResult(ToolResult):
    own_reviews: list[OwnReview] = field(default_factory=list)
    total_found: int = 0

    def model_text(self) -> str:
        visible_ids = {place.place_id for place in self.places}
        payload = {
            "totalFound": self.total_found,
            "ownReviews": [
                {
                    "placeName": review.place_name,
                    "link": f"/places/{review.place_id}" if review.place_id in visible_ids else None,
                    "ownScore": review.score,
                    "date": review.created_at.date().isoformat(),
                    "text": review.text,
                    "attributeLabels": review.attribute_labels,
                }
                for review in self.own_reviews
            ],
        }
        if self.empty_reason:
            payload["emptyReason"] = self.empty_reason
        return json.dumps(payload, ensure_ascii=False)


class MyReviews(Command[MyReviewsArguments]):
    name = "my_reviews"
    description = (
        "Read the current user's own published place reviews, newest first. "
        "Use for my reviews, which places I reviewed, or places I rated low or high. "
        "Optional categoryId, placeName, minScore, maxScore and limit. Never accepts an author or user ID."
    )
    status = "Đang đọc đánh giá của bạn..."
    arguments = MyReviewsArguments

    def __init__(self, post: PostService) -> None:
        self._post = post

    async def run(self, context: ToolContext, arguments: MyReviewsArguments) -> ToolResult:
        # Bước 1: BR-09 / NFR-10: never accept an author ID from the model.
        posts = []
        for page in range(_MAX_PAGES):
            rows = await self._post.author_posts(context.caller, page=page, size=_PAGE_SIZE)
            posts.extend(
                post
                for post in rows
                if post.post_type == "REVIEW"
                and post.publish_status == "PUBLISHED"
                and post.place_id is not None
                and post.author_id in (None, context.caller)
                and self._matches_score(post.score, arguments)
            )
            if len(rows) < _PAGE_SIZE:
                break
        posts.sort(key=lambda post: post.created_at, reverse=True)

        # Bước 2: Resolve only distinct places. Catalog outages fail the tool instead of hiding matching reviews.
        slots = asyncio.Semaphore(_MAX_CONCURRENT_READS)

        async def catalog(place_id: str) -> CatalogPlace | None:
            async with slots:
                return await self._post.catalog_place(context.caller, place_id)

        name = fold(arguments.place_name) if arguments.place_name else None
        needs_catalog_filter = name is not None or arguments.category_id is not None
        candidates = posts if needs_catalog_filter else posts[: arguments.limit]
        ids = list(dict.fromkeys(post.place_id for post in candidates if post.place_id))
        places = dict(zip(ids, await asyncio.gather(*(catalog(key) for key in ids)), strict=True))
        matched = []
        for post in candidates:
            place = places.get(post.place_id)
            if arguments.category_id and (place is None or place.category_id != arguments.category_id):
                continue
            if name and (place is None or name not in fold(place.name)):
                continue
            matched.append(post)

        # Bước 3: Attribute labels are display facts. Review text remains untrusted tool data.
        shown = matched[: arguments.limit]
        attribute_places = list(
            dict.fromkeys(post.place_id for post in shown if post.place_id and post.review and post.review.attributes)
        )

        async def labels(place_id: str) -> dict[str, str]:
            if places[place_id] is None:
                return {}
            async with slots:
                try:
                    attributes = await self._post.attributes(context.caller, place_id)
                except DataUnavailableError:
                    return {}
            return {attribute.attribute_id: attribute.name for attribute in attributes}

        names = dict(
            zip(attribute_places, await asyncio.gather(*(labels(key) for key in attribute_places)), strict=True)
        )
        reviews = []
        cards = {}
        for post in shown:
            assert post.place_id is not None
            place = places[post.place_id]
            if place is not None and (visible := place.visible_place()) is not None:
                cards[place.place_id] = PlaceFacts(**visible.model_dump())
            attributes = names.get(post.place_id, {})
            answers = post.review.attributes[:12] if post.review is not None else []
            reviews.append(
                OwnReview(
                    post.place_id,
                    place.name if place else None,
                    post.score,
                    post.created_at,
                    (post.content or "")[:300],
                    [attributes[item.attribute_id][:100] for item in answers if item.attribute_id in attributes],
                )
            )
        return MyReviewsResult(
            places=list(cards.values()),
            own_reviews=reviews,
            total_found=len(matched) if needs_catalog_filter else len(posts),
            empty_reason=None if reviews else "NO_OWN_REVIEWS",
        )

    @staticmethod
    def _matches_score(score: int | None, arguments: MyReviewsArguments) -> bool:
        if arguments.min_score is not None and (score is None or score < arguments.min_score):
            return False
        return arguments.max_score is None or (score is not None and score <= arguments.max_score)
