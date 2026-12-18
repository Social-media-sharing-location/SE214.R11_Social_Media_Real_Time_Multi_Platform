"""Find caller-visible catalog places near an in-memory origin.

Bước 1: Read a bounded set of catalog pages with the requested filters.
Bước 2: Sort by distance and select within the requested radius or the fallback.
"""

from dataclasses import dataclass
from typing import Any

from app.clients.models import Place
from app.clients.post_service import PostService
from app.tools.itinerary_route import Coordinates, haversine_km

_PAGES = 3
_PAGE_SIZE = 100
_DISTANCE_STEP_METERS = 50
_FALLBACK_METERS = 30_000


@dataclass(frozen=True)
class NearbyPlace:
    place: Place
    coordinates: Coordinates
    meters: float

    @property
    def rounded_meters(self) -> int:
        # NFR-15: project only rounded distances, e.g. 1,223 m becomes 1,200 m.
        return round(self.meters / _DISTANCE_STEP_METERS) * _DISTANCE_STEP_METERS


async def nearby_places(
    post: PostService, caller: str, params: dict[str, Any], origin: Coordinates, *, radius_meters: int, limit: int
) -> tuple[list[NearbyPlace], bool]:
    candidates: dict[str, NearbyPlace] = {}
    # Bước 1: NFR-15: only catalog filters and paging are sent downstream.
    for page in range(_PAGES):
        rows = await post.catalog_search(caller, {**params, "page": page}, size=_PAGE_SIZE)
        for row in rows:
            point = row.location
            if point is None or point.latitude is None or point.longitude is None:
                continue
            if (place := row.visible_place()) is not None:
                coordinates = (point.latitude, point.longitude)
                candidates[place.place_id] = NearbyPlace(place, coordinates, haversine_km(origin, coordinates) * 1000)
        if len(rows) < _PAGE_SIZE:
            break

    # Bước 2: Apply the radius before rounding so 5,010 m stays outside a 5 km search.
    ordered = sorted(candidates.values(), key=lambda row: row.meters)
    inside = [row for row in ordered if row.meters <= radius_meters]
    selected = inside or [row for row in ordered if row.meters <= _FALLBACK_METERS]
    return selected[:limit], bool(selected and not inside)
