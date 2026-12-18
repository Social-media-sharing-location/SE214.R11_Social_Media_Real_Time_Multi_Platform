"""Tools · search Command · resolve catalog areas before looking up matching places."""

import re
import unicodedata

from pydantic import Field

from app.clients.models import Area, CategoryId, Identifier, Rating
from app.clients.post_service import PostService
from app.tools.base import Arguments, Command, PlaceFacts, ToolContext, ToolResult
from app.tools.nearby import nearby_places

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


async def resolve_area(post: PostService, caller: str, value: str) -> Area | None:
    wanted = _area_key(value)
    matches = [
        area for area in await post.areas(caller) if value.casefold() == area.id or wanted == _area_key(area.name)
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
            return ToolResult(error=context.missing_location_error)
        caller = context.caller
        params = arguments.model_dump(
            by_alias=True, exclude={"area_id", "attribute_ids", "near_me", "radius_meters"}, exclude_none=True
        )
        if arguments.area_id:
            area = await resolve_area(self._post, caller, arguments.area_id)
            if area is None:
                return ToolResult(error="UNKNOWN_OR_AMBIGUOUS_AREA")
            params["areaIds"] = area.id
        if arguments.attribute_ids:
            params["attributeIds"] = ",".join(arguments.attribute_ids)
        if arguments.near_me and context.location is not None:
            rows, outside_radius = await nearby_places(
                self._post, caller, params, context.location, radius_meters=arguments.radius_meters, limit=6
            )
            return ToolResult(
                places=[PlaceFacts(**row.place.model_dump(), distance_meters=row.rounded_meters) for row in rows],
                empty_reason=None if rows else "NO_PLACES_NEARBY",
                outside_radius=outside_radius,
            )
        return ToolResult(
            places=[PlaceFacts(**place.model_dump()) for place in await self._post.search(caller, params)]
        )
