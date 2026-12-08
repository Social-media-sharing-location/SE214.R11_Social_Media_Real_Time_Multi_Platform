"""Tools · search Command · resolve catalog areas before looking up matching places."""

import re
import unicodedata
from typing import Literal

from pydantic import Field

from app.clients.models import Identifier, Rating
from app.clients.post_service import PostService
from app.tools.base import Arguments, Command, PlaceFacts, ToolResult

# Matches the separator in "quan-1". Skips the letters in "quan".
_AREA_SEPARATOR = re.compile(r"[^a-z0-9]+")
# Matches "quan " in "quan 1". Skips "quan" in "pho quan".
_AREA_PREFIX = re.compile(r"^(tp |thanh pho |quan |huyen )")


def _area_key(value: str) -> str:
    folded = unicodedata.normalize("NFD", value.casefold().replace("đ", "d"))
    words = _AREA_SEPARATOR.sub(" ", "".join(char for char in folded if not unicodedata.combining(char))).strip()
    return _AREA_PREFIX.sub("", words)


class SearchArguments(Arguments):
    q: str | None = Field(default=None, min_length=1, max_length=160)
    category_id: Literal["cafe", "restaurant-food", "fashion-store"] | None = Field(default=None, alias="categoryId")
    area_id: str | None = Field(default=None, alias="areaId", min_length=1, max_length=80)
    attribute_ids: list[Identifier] | None = Field(default=None, alias="attributeIds", min_length=1, max_length=5)
    min_rating: Rating | None = Field(default=None, alias="minRating")


class SearchPlaces(Command[SearchArguments]):
    name = "search_places"
    description = (
        "Search places by name/address q, categoryId, areaId (area name or catalog ID), attributeIds and minRating. "
        "For a quiet café or group study use categoryId=cafe and attributeIds=['quiet-space']; "
        "put the district in areaId and omit q unless searching for a name or address."
    )
    status = "Đang tìm quán..."
    arguments = SearchArguments

    def __init__(self, post: PostService) -> None:
        self._post = post

    async def run(self, caller: str, arguments: SearchArguments) -> ToolResult:
        params = arguments.model_dump(by_alias=True, exclude={"area_id", "attribute_ids"}, exclude_none=True)
        if arguments.area_id:
            wanted = _area_key(arguments.area_id)
            areas = await self._post.areas(caller)
            matches = [
                area.id for area in areas if arguments.area_id.casefold() == area.id or wanted == _area_key(area.name)
            ]
            if len(matches) != 1:
                return ToolResult(error="UNKNOWN_OR_AMBIGUOUS_AREA")
            params["areaIds"] = matches[0]
        if arguments.attribute_ids:
            params["attributeIds"] = ",".join(arguments.attribute_ids)
        return ToolResult(
            places=[PlaceFacts(**place.model_dump()) for place in await self._post.search(caller, params)]
        )
