"""Serialize the route for the UI and the selected place facts for the model."""

import json
from dataclasses import dataclass
from typing import Any

from app.clients.models import CategoryId
from app.tools.base import PlaceFacts, ToolResult
from app.tools.itinerary_route import Coordinates, leg_distances, maps_url, shortest_alternative


@dataclass(frozen=True)
class Stop:
    activity: str
    category_id: CategoryId
    place: PlaceFacts | None
    coordinates: Coordinates | None

    def payload(self) -> dict[str, Any]:
        return {
            "activity": self.activity,
            "categoryId": self.category_id,
            "place": self.place.payload() if self.place else None,
        }


def _order_payload(stops: list[Stop], points: tuple[Coordinates, ...]) -> dict[str, Any]:
    legs = leg_distances(points)
    return {
        "stops": [stop.payload() for stop in stops],
        "legKm": [round(km, 2) for km in legs],
        "totalKm": round(sum(legs), 2),
        "mapsUrl": maps_url(points),
    }


class ItineraryResult(ToolResult):
    def __init__(self, stops: list[Stop]) -> None:
        super().__init__(kind="itinerary", places=[stop.place for stop in stops if stop.place is not None])
        self._stops = stops

    def model_text(self) -> str:
        # NFR-10 / NFR-15: pass catalog facts only. The Maps URL belongs in the structured event.
        return json.dumps({"itinerary": [stop.payload() for stop in self._stops]}, ensure_ascii=False)

    def event_payload(self) -> dict[str, Any]:
        found = [stop for stop in self._stops if stop.coordinates is not None]
        points = tuple(stop.coordinates for stop in found if stop.coordinates is not None)
        payload = _order_payload(self._stops, points)
        if (order := shortest_alternative(points)) is not None:
            # FR-14: present the alternative as a choice. Keep missing stops in their original slots.
            reordered = iter(found[index] for index in order)
            stops = [next(reordered) if stop.place is not None else stop for stop in self._stops]
            payload["alternative"] = _order_payload(stops, tuple(points[index] for index in order))
        return payload
