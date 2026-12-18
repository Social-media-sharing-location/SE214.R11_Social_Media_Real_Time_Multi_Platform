"""Tools · details Command · collect visible facts and reviews for one place."""

import asyncio

from pydantic import Field

from app.clients.models import Identifier
from app.clients.post_service import PostService
from app.clients.recommendation_service import Aspect, RecommendationService
from app.errors import DataUnavailableError
from app.tools.base import Arguments, Command, PlaceFacts, ToolContext, ToolResult


class DetailArguments(Arguments):
    place_id: Identifier = Field(alias="placeId")


class PlaceDetails(Command[DetailArguments]):
    name = "place_details"
    description = (
        "Read a place by ID, its official rating and attributes, public AI aspects and recent visible reviews."
    )
    status = ("Đang xem thông tin quán...", "Checking place details...")
    guidance = (
        "Dùng cho thông tin hoặc đánh giá của một quán cụ thể. Không đoán danh tính người viết. "
        "Ví dụ: Quán Mây ở đâu? What do people say about Lá?"
    )
    arguments = DetailArguments

    def __init__(self, post: PostService, recommendations: RecommendationService) -> None:
        self._post = post
        self._recommendations = recommendations

    async def facts(self, caller: str, place_id: str) -> PlaceFacts | None:
        place = await self._post.place(caller, place_id)
        if place is None:
            return None
        rating, attributes, aspects = await asyncio.gather(
            self._post.rating(caller, place_id),
            self._post.attributes(caller, place_id),
            self._aspects(caller, place_id),
        )
        data = place.model_dump() | {"rating": rating.rating, "review_count": rating.n_review}
        return PlaceFacts(**data, attributes=attributes, aspects=aspects)

    async def _aspects(self, caller: str, place_id: str) -> list[Aspect]:
        try:
            return await self._recommendations.aspects(caller, place_id)
        except DataUnavailableError:
            # Official numbers remain available during an outage of the supplemental AI source.
            return []

    async def run(self, context: ToolContext, arguments: DetailArguments) -> ToolResult:
        place_id = arguments.place_id
        place = await self.facts(context.caller, place_id)
        if place is None:
            return ToolResult(error="PLACE_NOT_AVAILABLE")
        return ToolResult(places=[place], reviews=await self._post.reviews(context.caller, place_id))
