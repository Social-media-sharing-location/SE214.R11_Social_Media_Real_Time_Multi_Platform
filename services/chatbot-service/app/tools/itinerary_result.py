"""Itinerary contract · catalog choices, stop order and notes for the UI."""

import json
from dataclasses import dataclass
from typing import Any, Literal

from app.clients.models import CategoryId
from app.tools.base import PlaceFacts, ToolResult
from app.tools.itinerary_answer import itinerary_answer
from app.tools.itinerary_route import Coordinates, Option

type NoteCode = Literal["UNSUPPORTED_ACTIVITY", "LEFT_OUT", "BUDGET_NOT_MET", "NO_PLACE"]


@dataclass(frozen=True)
class Choice:
    place: PlaceFacts
    coordinates: Coordinates

    def payload(self) -> dict[str, Any]:
        lat, lng = self.coordinates
        return {**self.place.payload(), "latitude": lat, "longitude": lng}


@dataclass(frozen=True)
class Stop:
    activity: str
    category_id: CategoryId
    suggested: bool
    time: str | None
    choices: list[Choice]

    def payload(self, *, for_model: bool = False) -> dict[str, Any]:
        return {
            "activity": self.activity,
            "categoryId": self.category_id,
            "suggested": self.suggested,
            "time": self.time,
            "choices": [
                {"name": choice.place.name, "placeId": choice.place.place_id} if for_model else choice.payload()
                for choice in self.choices
            ],
        }


@dataclass(frozen=True)
class Note:
    code: NoteCode
    items: list[str]


class ItineraryResult(ToolResult):
    def __init__(
        self,
        area_name: str,
        stops: list[Stop],
        options: list[Option],
        notes: list[Note],
        *,
        starts_near_user: bool = False,
        outside_radius: bool = False,
    ) -> None:
        # NFR-10 / BR-09: use catalog facts only. No review data is part of this result.
        places = {choice.place.place_id: choice.place for stop in stops for choice in stop.choices}
        super().__init__(kind="itinerary", places=list(places.values()), outside_radius=outside_radius)
        self.area_name = area_name
        self.stops = stops
        self.options = options
        self.notes = notes
        self.starts_near_user = starts_near_user

    def _payload(self, *, for_model: bool = False) -> dict[str, Any]:
        return {
            "areaName": self.area_name,
            "startsNearUser": self.starts_near_user,
            "stops": [stop.payload(for_model=for_model) for stop in self.stops],
            "options": [{"kind": option.kind, "placeIds": list(option.place_ids)} for option in self.options],
            "notes": [{"code": note.code, "items": note.items} for note in self.notes],
        }

    def final_answer(self, vietnamese: bool, question: str) -> str:
        return itinerary_answer(self, vietnamese=vietnamese)

    def model_text(self) -> str:
        return json.dumps({"itinerary": self._payload(for_model=True)}, ensure_ascii=False)

    def event_payload(self) -> dict[str, Any]:
        return self._payload()
