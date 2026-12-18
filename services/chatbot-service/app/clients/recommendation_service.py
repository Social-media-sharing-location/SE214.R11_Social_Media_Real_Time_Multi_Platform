"""Clients · recommendation adapter · read caller recommendations and review evidence."""

from typing import Literal

from pydantic import BaseModel, Field

from app.clients.http import ServiceReader
from app.clients.models import CategoryId, Count, Place, Rating, Review, ServiceData, parse

Intent = Literal["study", "date", "quick", "chill"]


class Aspect(ServiceData):
    label: str = Field(max_length=255)
    praise_count: Count
    complaint_count: Count


class _Recommendations(BaseModel):
    items: list[Place]


class _Aspects(BaseModel):
    aspects: list[Aspect]


class FriendReviewStats(ServiceData):
    count: Count
    average_rating: Rating
    latest_review_at: str


class FriendReviewedPlace(Place):
    friend_reviews: FriendReviewStats
    latest_review: Review


class FriendsReviewsReply(ServiceData):
    items: list[FriendReviewedPlace]
    has_friends: bool


class RecommendationService:
    def __init__(self, reader: ServiceReader) -> None:
        self._reader = reader

    async def recommendations(
        self,
        caller: str,
        intent: Intent | None = None,
        *,
        category_id: CategoryId | None = None,
        place_ids: list[str] | None = None,
        limit: int = 6,
    ) -> list[Place]:
        params = {"intent": intent} if intent else {}
        if category_id is not None:
            params["categoryId"] = category_id
        if place_ids is not None:
            params["placeIds"] = ",".join(place_ids)
        data = await self._reader.get("/api/recommendations", caller, limit=limit, **params)
        return parse(_Recommendations, data).items[:limit]

    async def aspects(self, caller: str, place_id: str) -> list[Aspect]:
        data = await self._reader.get(f"/internal/recommendations/places/{place_id}/aspects", caller)
        return parse(_Aspects, data).aspects[:8] if data is not None else []

    async def friends_reviews(
        self, caller: str, *, category_id: CategoryId | None = None, limit: int = 6
    ) -> FriendsReviewsReply:
        params = {"categoryId": category_id} if category_id is not None else {}
        data = await self._reader.get("/internal/recommendations/friends-reviews", caller, limit=limit, **params)
        return parse(FriendsReviewsReply, data)
