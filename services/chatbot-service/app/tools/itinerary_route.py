"""Select route options in the requested stop order.

Bước 1: Score every combination of distinct catalog places.
Bước 2: Pick the best fit, shortest route and least overlap.
Bước 3: Keep distinct options and restore empty stop slots.
"""

from dataclasses import dataclass
from itertools import pairwise, product
from math import asin, cos, radians, sin, sqrt
from typing import Literal

type Coordinates = tuple[float, float]
type OptionKind = Literal["taste", "rated", "nearby", "fresh"]

DISTANCE_WEIGHT = 0.15


@dataclass(frozen=True)
class Candidate:
    coordinates: Coordinates
    rank: int
    place_id: str


@dataclass(frozen=True)
class Option:
    kind: OptionKind
    place_ids: tuple[str | None, ...]


@dataclass(frozen=True)
class _Route:
    place_ids: tuple[str, ...]
    fit: float
    distance: float

    @property
    def taste(self) -> float:
        return self.fit - DISTANCE_WEIGHT * self.distance


def haversine_km(start: Coordinates, end: Coordinates) -> float:
    lat1, lng1 = map(radians, start)
    lat2, lng2 = map(radians, end)
    chord = sin((lat2 - lat1) / 2) ** 2 + cos(lat1) * cos(lat2) * sin((lng2 - lng1) / 2) ** 2
    return 2 * 6371 * asin(sqrt(min(1.0, chord)))


def _routes(groups: list[list[Candidate]], origin: Coordinates | None) -> list[_Route]:
    routes = []
    # FR-14: Exhaustive search is bounded at 5^4 = 625 combinations, so each strategy finds its optimum.
    for choices in product(*(group for group in groups if group)):
        ids = tuple(choice.place_id for choice in choices)
        if len(set(ids)) != len(ids):
            continue
        # Rank 0 contributes 1.0 and rank 1 contributes 0.8. The 0.2 gain pays for 0.2 / 0.15 ≈ 1.33 km.
        fit = sum(1 - choice.rank / 5 for choice in choices)
        distance = sum(haversine_km(start.coordinates, end.coordinates) for start, end in pairwise(choices))
        # FR-14: origin → A (1 km) + A → B (2 km) totals 3 km. An area-only route totals 2 km.
        if origin is not None:
            distance += haversine_km(origin, choices[0].coordinates)
        routes.append(_Route(ids, fit, distance))
    return routes


def route_options(
    groups: list[list[Candidate]], *, cold_start: bool = False, origin: Coordinates | None = None
) -> list[Option]:
    # Bước 1: Empty stops are skipped in route scoring and retained in the payload.
    if sum(bool(group) for group in groups) < 2 or not (routes := _routes(groups, origin)):
        return []

    # Bước 2: Apply the three objectives to the same set of valid routes.
    taste = max(routes, key=lambda route: route.taste)
    nearby = min(routes, key=lambda route: (route.distance, -route.fit))
    used = set(taste.place_ids) | set(nearby.place_ids)
    fresh = min(routes, key=lambda route: (len(used.intersection(route.place_ids)), -route.taste))

    # Bước 3: A different assignment of the same venues is still the same set of places.
    first_kind: OptionKind = "rated" if cold_start else "taste"
    strategies: tuple[tuple[OptionKind, _Route], ...] = ((first_kind, taste), ("nearby", nearby), ("fresh", fresh))
    seen: set[frozenset[str]] = set()
    options = []
    for kind, route in strategies:
        places = frozenset(route.place_ids)
        if places not in seen:
            ids = iter(route.place_ids)
            options.append(Option(kind, tuple(next(ids) if group else None for group in groups)))
            seen.add(places)
    return options
