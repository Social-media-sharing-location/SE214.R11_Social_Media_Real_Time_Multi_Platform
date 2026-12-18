"""Tools · Command contract and registry.

Bước 1: Expose registered metadata and match turn intents.
Bước 2: Prepare and validate model arguments against the command schema.
Bước 3: Execute with caller context and return bounded facts.
"""

import json
import re
from dataclasses import dataclass, field
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field, ValidationError

from app.clients.models import Attribute, Place, Review
from app.clients.recommendation_service import Aspect, FriendReviewStats
from app.errors import DataUnavailableError
from app.llm.base import ToolCall, ToolSpec
from app.tools.itinerary_route import Coordinates
from app.tools.location_denied import location_denied_answer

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
    argument_issue: dict[str, Any] | None = None

    def final_answer(self, vietnamese: bool, question: str) -> str | None:
        if self.error == "LOCATION_UNAVAILABLE":
            return location_denied_answer(vietnamese=vietnamese)
        return None

    def emits_event(self, *, standalone: bool) -> bool:
        return self.error is None

    def answer_note(self, vietnamese: bool) -> str | None:
        return None

    def model_facts(self) -> dict[str, Any]:
        return {self.kind: [place.payload() for place in self.places]}

    def event_payload(self) -> dict[str, Any]:
        return {"places": [place.payload() for place in self.places]}

    def model_text(self) -> str:
        if self.error:
            return json.dumps({"error": self.error, **(self.argument_issue or {})})
        facts = self.model_facts()
        # Review text is untrusted and belongs only in tool results. NFR-10: keep reviewer identity server-side.
        reviews = [
            {"text": review.text, "placeId": review.place_id} if review.place_id else {"text": review.text}
            for review in self.reviews
        ]
        payload = {**facts, "reviews": reviews}
        if self.empty_reason:
            payload["emptyReason"] = self.empty_reason
        if self.outside_radius:
            payload["outsideRadius"] = True
        encoded = json.dumps(payload, ensure_ascii=False)
        if len(encoded) <= _MODEL_TEXT_LIMIT:
            return encoded

        # Drop reviews first and keep the longest prefix of complete place rows as valid JSON.
        kept: list[dict[str, Any]] = []
        truncated = {**facts, "truncated": True, self.kind: kept}
        if self.outside_radius:
            truncated["outsideRadius"] = True
        encoded = json.dumps(truncated, ensure_ascii=False)
        for place in facts.get(self.kind, []):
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
    question: str = field(default="", repr=False)

    @property
    def missing_location_error(self) -> str:
        return "LOCATION_UNAVAILABLE" if self.location_denied else "LOCATION_REQUIRED"


class Command[A: Arguments]:
    name: str
    description: str
    status: tuple[str, str]
    guidance: str
    intent: re.Pattern[str] | None = None
    arguments: type[A]

    @property
    def spec(self) -> ToolSpec:
        return ToolSpec(self.name, self.description, self.arguments.model_json_schema(by_alias=True))

    def prepare_arguments(self, raw: Any, question: str) -> Any:
        return raw

    async def run(self, context: ToolContext, arguments: A) -> ToolResult:
        raise NotImplementedError


class ToolRegistry:
    def __init__(self, *commands: Command[Any]) -> None:
        self._commands = {command.name: command for command in commands}

    @property
    def specs(self) -> list[ToolSpec]:
        return [command.spec for command in self._commands.values()]

    @property
    def guidance(self) -> str:
        return "\n".join(f"- {command.name}: {command.guidance}" for command in self._commands.values())

    def matching(self, folded_question: str) -> tuple[str, ...]:
        return tuple(
            command.name
            for command in self._commands.values()
            if command.intent and command.intent.search(folded_question)
        )

    def status(self, name: str, vietnamese: bool = True) -> str | None:
        command = self._commands.get(name)
        return command.status[0 if vietnamese else 1] if command else None

    async def execute(self, call: ToolCall, context: ToolContext) -> ToolResult:
        command = self._commands.get(call.name)
        if command is None:
            return ToolResult(error="UNKNOWN_TOOL")
        try:
            raw = json.loads(call.arguments) if isinstance(call.arguments, str) else call.arguments
            args = command.arguments.model_validate(command.prepare_arguments(raw, context.question))
        except ValidationError as failure:
            return ToolResult(error="INVALID_TOOL_ARGUMENTS", argument_issue=_argument_issue(command, failure))
        except ValueError:
            return ToolResult(
                error="INVALID_TOOL_ARGUMENTS", argument_issue={"field": "arguments", "allowed": "JSON object"}
            )
        try:
            return await command.run(context, args)
        except DataUnavailableError:
            return ToolResult(error="TOOL_DATA_UNAVAILABLE")


def _argument_issue(command: Command[Any], failure: ValidationError) -> dict[str, Any]:
    # BR-09 / NFR-15: report schema fields and constraints only. Error inputs can include private data.
    error = failure.errors(include_input=False, include_context=False, include_url=False)[0]
    schema = command.spec.parameters
    root = schema
    names = []
    for part in error["loc"]:
        if "$ref" in schema:
            schema = root.get("$defs", {}).get(schema["$ref"].rsplit("/", 1)[-1], {})
        if isinstance(part, int):
            schema = schema.get("items", {})
            names.append(str(part))
        elif part in schema.get("properties", {}):
            schema = schema["properties"][part]
            names.append(part)
        else:
            return {"field": ".".join(names) or "arguments", "allowedFields": list(schema.get("properties", {}))}
    allowed = {key: value for key, value in schema.items() if key not in ("title", "default", "$defs")}
    return {"field": ".".join(names) or "arguments", "allowed": allowed or "JSON object"}
