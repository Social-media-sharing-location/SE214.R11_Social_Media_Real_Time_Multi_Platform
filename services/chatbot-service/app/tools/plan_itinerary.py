"""Plan a personalized outing.

Bước 1: Resolve the area and load its catalog candidates by category.
Bước 2: Filter unavailable places and rank as the caller.
Bước 3: Choose one place per available stop and offer a shorter order when warranted.
"""

import asyncio

from pydantic import Field

from app.clients.models import CategoryId
from app.clients.post_service import PostService
from app.clients.recommendation_service import RecommendationService
from app.tools.base import Arguments, Command, PlaceFacts, ToolContext, ToolResult
from app.tools.itinerary_result import ItineraryResult, Stop
from app.tools.itinerary_route import Candidate, Coordinates, best_choices
from app.tools.search_places import resolve_area

_CATALOG_LIMIT = 50
_RANKED_LIMIT = 5


class StopArguments(Arguments):
    category_id: CategoryId = Field(alias="categoryId")
    activity: str = Field(min_length=1, max_length=60)


class ItineraryArguments(Arguments):
    area_id: str = Field(alias="areaId", min_length=1, max_length=80)
    stops: list[StopArguments] = Field(min_length=2, max_length=4)


class PlanItinerary(Command[ItineraryArguments]):
    name = "plan_itinerary"
    description = (
        "Plan an outing with two to four activities in the user's stop order. "
        "Supply the known district or area in areaId and a short activity label and categoryId for each stop."
    )
    status = "Đang lên lịch đi chơi..."
    arguments = ItineraryArguments

    def __init__(self, post: PostService, recommendations: RecommendationService) -> None:
        self._post = post
        self._recommendations = recommendations

    async def run(self, context: ToolContext, arguments: ItineraryArguments) -> ToolResult:
        # Bước 1: resolve the area once, using the same catalog lookup as search_places.
        area_id = await resolve_area(self._post, context.caller, arguments.area_id)
        if area_id is None:
            return ToolResult(error="UNKNOWN_OR_AMBIGUOUS_AREA")

        # Bước 2: rank each requested category once, even when multiple stops share it.
        categories = list(dict.fromkeys(stop.category_id for stop in arguments.stops))
        ranked = await asyncio.gather(*(self._ranked(context.caller, area_id, category) for category in categories))
        by_category = dict(zip(categories, ranked, strict=True))
        groups = [by_category[stop.category_id][0] for stop in arguments.stops]

        # Bước 3: skip empty groups in route math and preserve a missing stop in the result.
        chosen = iter(best_choices(groups))
        stops: list[Stop] = []
        for stop, group in zip(arguments.stops, groups, strict=True):
            if group:
                candidate = next(chosen)
                facts = by_category[stop.category_id][1][candidate.place_id]
                stops.append(Stop(stop.activity, stop.category_id, facts, candidate.coordinates))
            else:
                stops.append(Stop(stop.activity, stop.category_id, None, None))
        return ItineraryResult(stops)

    async def _ranked(
        self, caller: str, area_id: str, category_id: CategoryId
    ) -> tuple[list[Candidate], dict[str, PlaceFacts]]:
        rows = await self._post.catalog_search(
            caller, {"areaIds": area_id, "categoryId": category_id}, size=_CATALOG_LIMIT
        )
        facts: dict[str, PlaceFacts] = {}
        coordinates: dict[str, Coordinates] = {}
        for row in rows:
            # BR-37 / BR-40: require ACTIVE business and record status and an unmerged place.
            place, location = row.visible_place(), row.location
            if place is None or location is None or location.latitude is None or location.longitude is None:
                continue
            if place.category_id != category_id:
                continue
            facts[place.place_id] = PlaceFacts(**place.model_dump())
            coordinates[place.place_id] = location.latitude, location.longitude
        if not facts:
            return [], facts

        # NFR-15: the ranking request carries place IDs and the caller identity with no viewer coordinates.
        recommendations = await self._recommendations.recommendations(
            caller, category_id=category_id, place_ids=list(facts), limit=_RANKED_LIMIT
        )
        return [
            Candidate(coordinates[place.place_id], rank, place.place_id)
            for rank, place in enumerate(recommendations)
            if place.place_id in facts
        ], facts
