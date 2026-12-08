"""Select places and order their open path using only catalog coordinates and ranks."""

from dataclasses import dataclass
from itertools import pairwise, permutations, product
from math import asin, cos, radians, sin, sqrt
from urllib.parse import urlencode

type Coordinates = tuple[float, float]

# Each extra kilometer costs 0.15 units of personalized fitness.
DISTANCE_WEIGHT = 0.15


@dataclass(frozen=True)
class Candidate:
    coordinates: Coordinates
    rank: int
    place_id: str


def haversine_km(start: Coordinates, end: Coordinates) -> float:
    lat1, lng1 = map(radians, start)
    lat2, lng2 = map(radians, end)
    chord = sin((lat2 - lat1) / 2) ** 2 + cos(lat1) * cos(lat2) * sin((lng2 - lng1) / 2) ** 2
    return 2 * 6371 * asin(sqrt(min(1.0, chord)))


def leg_distances(points: tuple[Coordinates, ...]) -> tuple[float, ...]:
    return tuple(haversine_km(start, end) for start, end in pairwise(points))


def best_choices(groups: list[list[Candidate]]) -> tuple[Candidate, ...]:
    def objective(choices: tuple[Candidate, ...]) -> float:
        # Use the personalized ranking order, including its reranking. Rank 0 has fit 1.0,
        # rank 1 has fit 0.8. The 0.2 gain pays for 0.2 / 0.15 ≈ 1.33 extra km.
        fit = sum(1 - candidate.rank / 5 for candidate in choices)
        distance = sum(leg_distances(tuple(candidate.coordinates for candidate in choices)))
        return fit - DISTANCE_WEIGHT * distance

    # Empty stops stay in the itinerary but contribute neither fit nor distance.
    return max(product(*(group for group in groups if group)), key=objective)


def shortest_alternative(points: tuple[Coordinates, ...]) -> tuple[int, ...] | None:
    def distance(order: tuple[int, ...]) -> float:
        return sum(leg_distances(tuple(points[index] for index in order)))

    original = tuple(range(len(points)))
    shortest = min(permutations(original), key=distance)
    total = distance(original)
    savings = total - distance(shortest)
    if savings > 0 and (savings >= 1 or savings >= 0.2 * total):
        return shortest
    return None


def maps_url(points: tuple[Coordinates, ...]) -> str | None:
    if len(points) < 2:
        return None
    coords = [f"{lat},{lng}" for lat, lng in points]
    params = {"api": "1", "origin": coords[0], "destination": coords[-1]}
    if len(coords) > 2:
        params["waypoints"] = "|".join(coords[1:-1])
    return "https://www.google.com/maps/dir/?" + urlencode(params)
