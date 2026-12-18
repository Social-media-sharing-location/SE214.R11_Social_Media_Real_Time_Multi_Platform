"""Tools · search Command · resolve catalog areas before looking up matching places."""

import re
import unicodedata
from typing import Any

from pydantic import Field

from app.clients.models import CategoryId, Identifier, Place, Rating
from app.clients.post_service import PostService
from app.tools.base import Arguments, Command, PlaceFacts, ToolContext, ToolResult
from app.tools.itinerary_route import Coordinates, haversine_km

# Each nearby lookup ranks up to 300 filtered catalog rows with at most three catalog reads.
_NEARBY_PAGES = 3
_NEARBY_PAGE_SIZE = 100
_DISTANCE_STEP_METERS = 50
# Keep outside-radius suggestions local even when the catalog has no closer matches.
_MAX_FALLBACK_DISTANCE_METERS = 30_000

# Matches the separator in "quan-1". Skips the letters in "quan".
_AREA_SEPARATOR = re.compile(r"[^a-z0-9]+")
# Matches "quan " in "quan 1" and "district " in "district 1". Skips "quan" in "pho quan".
_AREA_PREFIX = re.compile(r"^(tp |thanh pho |quan |huyen |district )")
# Matches district abbreviations such as "q1" and "q 1". Skips non-numeric area names.
_DISTRICT_SHORT = re.compile(r"^q ?([0-9]+)$")


def _area_key(value: str) -> str:
    folded = unicodedata.normalize("NFD", value.casefold().replace("đ", "d"))
    words = _AREA_SEPARATOR.sub(" ", "".join(char for char in folded if not unicodedata.combining(char))).strip()
    if match := _DISTRICT_SHORT.fullmatch(words):
        return match[1]
    return _AREA_PREFIX.sub("", words)


async def resolve_area(post: PostService, caller: str, value: str) -> str | None:
    wanted = _area_key(value)
    matches = [
        area.id for area in await post.areas(caller) if value.casefold() == area.id or wanted == _area_key(area.name)
    ]
    return matches[0] if len(matches) == 1 else None


class SearchArguments(Arguments):
    q: str | None = Field(default=None, min_length=1, max_length=160)
    category_id: CategoryId | None = Field(default=None, alias="categoryId")
    area_id: str | None = Field(default=None, alias="areaId", min_length=1, max_length=80)
    attribute_ids: list[Identifier] | None = Field(default=None, alias="attributeIds", min_length=1, max_length=5)
    min_rating: Rating | None = Field(default=None, alias="minRating")
    near_me: bool = Field(default=False, alias="nearMe")
    radius_meters: int = Field(default=3000, alias="radiusMeters", ge=100, le=50_000)


class SearchPlaces(Command[SearchArguments]):
    name = "search_places"
    description = (
        "Search places by name/address q, categoryId, areaId (area name or catalog ID), attributeIds and minRating. "
        "Use nearMe=true for places near the user, with optional radiusMeters (default 3000). "
        "For a quiet café or group study use categoryId=cafe and attributeIds=['quiet-space']; "
        "put the district in areaId and omit q unless searching for a name or address."
    )
    status = "Đang tìm quán..."
    arguments = SearchArguments

    def __init__(self, post: PostService) -> None:
        self._post = post

    async def run(self, context: ToolContext, arguments: SearchArguments) -> ToolResult:
        if arguments.near_me and context.location is None:
            return ToolResult(error="LOCATION_UNAVAILABLE")
        caller = context.caller
        params = arguments.model_dump(
            by_alias=True, exclude={"area_id", "attribute_ids", "near_me", "radius_meters"}, exclude_none=True
        )
        if arguments.area_id:
            area_id = await resolve_area(self._post, caller, arguments.area_id)
            if area_id is None:
                return ToolResult(error="UNKNOWN_OR_AMBIGUOUS_AREA")
            params["areaIds"] = area_id
        if arguments.attribute_ids:
            params["attributeIds"] = ",".join(arguments.attribute_ids)
        if arguments.near_me and context.location is not None:
            return await self._nearby(caller, params, context.location, arguments.radius_meters)
        return ToolResult(
            places=[PlaceFacts(**place.model_dump()) for place in await self._post.search(caller, params)]
        )

    async def _nearby(self, caller: str, params: dict[str, Any], origin: Coordinates, radius_meters: int) -> ToolResult:
        candidates: list[tuple[float, Place]] = []
        for page in range(_NEARBY_PAGES):
            rows = await self._post.catalog_search(caller, {**params, "page": page}, size=_NEARBY_PAGE_SIZE)
            for row in rows:
                point = row.location
                if point is None or point.latitude is None or point.longitude is None:
                    continue
                if (place := row.visible_place()) is not None:
                    distance = haversine_km(origin, (point.latitude, point.longitude)) * 1000
                    candidates.append((distance, place))
            if len(rows) < _NEARBY_PAGE_SIZE:
                break

        candidates.sort(key=lambda row: row[0])
        inside = [row for row in candidates if row[0] <= radius_meters]
        selected = inside or [row for row in candidates if row[0] <= _MAX_FALLBACK_DISTANCE_METERS]
        if not selected:
            return ToolResult(empty_reason="NO_PLACES_NEARBY")
        return ToolResult(
            places=[
                PlaceFacts(
                    **place.model_dump(),
                    distance_meters=round(distance / _DISTANCE_STEP_METERS) * _DISTANCE_STEP_METERS,
                )
                for distance, place in selected[:6]
            ],
            outside_radius=not inside,
        )
