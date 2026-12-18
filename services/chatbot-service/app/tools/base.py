"""Tools · Command contract and registry · validate arguments and serialize facts for each model step."""

import json
from dataclasses import dataclass, field
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field

from app.clients.models import Attribute, Place, Review
from app.clients.recommendation_service import Aspect, FriendReviewStats
from app.errors import DataUnavailableError
from app.llm.base import ToolCall, ToolSpec
from app.tools.itinerary_route import Coordinates

_MODEL_TEXT_LIMIT = 12_000


class Arguments(BaseModel):
    model_config = ConfigDict(strict=True, extra="forbid", str_strip_whitespace=True, allow_inf_nan=False)


class PlaceFacts(Place):
    attributes: list[Attribute] = Field(default_factory=list)
    aspects: list[Aspect] = Field(default_factory=list)
    friend_reviews: FriendReviewStats | None = None
    distance_meters: int | None = None

    def payload(self) -> dict[str, Any]:
        exclude = {key for key in ("friend_reviews", "distance_meters") if getattr(self, key) is None}
        return {**self.model_dump(by_alias=True, exclude=exclude), "link": self.link}


@dataclass
class ToolResult:
    kind: Literal["places", "comparison", "itinerary"] = "places"
    places: list[PlaceFacts] = field(default_factory=list)
    reviews: list[Review] = field(default_factory=list)
    error: str | None = None
    empty_reason: Literal["NO_FRIENDS", "NO_FRIEND_REVIEWS", "NO_PLACES_NEARBY", "NO_OWN_REVIEWS"] | None = None
    outside_radius: bool = False

    def event_payload(self) -> dict[str, Any]:
        return {"places": [place.payload() for place in self.places]}

    def model_text(self) -> str:
        if self.error:
            return json.dumps({"error": self.error})
        places = [place.payload() for place in self.places]
        # Review text is untrusted and belongs only in tool results. NFR-10: keep reviewer identity server-side.
        reviews = [
            {"text": review.text, "placeId": review.place_id} if review.place_id else {"text": review.text}
            for review in self.reviews
        ]
        payload = {self.kind: places, "reviews": reviews}
        if self.empty_reason:
            payload["emptyReason"] = self.empty_reason
        if self.outside_radius:
            payload["outsideRadius"] = True
        encoded = json.dumps(payload, ensure_ascii=False)
        if len(encoded) <= _MODEL_TEXT_LIMIT:
            return encoded

        # Drop reviews first and keep the longest prefix of complete place rows as valid JSON.
        kept: list[dict[str, Any]] = []
        truncated = {"truncated": True, self.kind: kept}
        if self.outside_radius:
            truncated["outsideRadius"] = True
        encoded = json.dumps(truncated, ensure_ascii=False)
        for place in places:
            kept.append(place)
            candidate = json.dumps(truncated, ensure_ascii=False)
            if len(candidate) > _MODEL_TEXT_LIMIT:
                break
            encoded = candidate
        return encoded


@dataclass(frozen=True)
class ToolContext:
    caller: str
    # NFR-06 / NFR-15: per-turn location stays outside Command arguments, results and model messages.
    location: Coordinates | None = field(default=None, repr=False)
    vietnamese: bool = True
    location_denied: bool = False

    @property
    def missing_location_error(self) -> str:
        return "LOCATION_UNAVAILABLE" if self.location_denied else "LOCATION_REQUIRED"


class Command[A: Arguments]:
    name: str
    description: str
    status: str
    arguments: type[A]

    @property
    def spec(self) -> ToolSpec:
        return ToolSpec(self.name, self.description, self.arguments.model_json_schema(by_alias=True))

    async def run(self, context: ToolContext, arguments: A) -> ToolResult:
        raise NotImplementedError


class ToolRegistry:
    def __init__(self, *commands: Command[Any]) -> None:
        self._commands = {command.name: command for command in commands}

    @property
    def specs(self) -> list[ToolSpec]:
        return [command.spec for command in self._commands.values()]

    def status(self, name: str) -> str | None:
        command = self._commands.get(name)
        return command.status if command else None

    async def execute(self, call: ToolCall, context: ToolContext) -> ToolResult:
        command = self._commands.get(call.name)
        if command is None:
            return ToolResult(error="UNKNOWN_TOOL")
        try:
            raw = json.loads(call.arguments) if isinstance(call.arguments, str) else call.arguments
            args = command.arguments.model_validate(raw)
        except ValueError:
            return ToolResult(error="INVALID_TOOL_ARGUMENTS")
        try:
            return await command.run(context, args)
        except DataUnavailableError:
            return ToolResult(error="TOOL_DATA_UNAVAILABLE")
