"""Plan a route using catalog coordinates and personalized ranks.

1. Choose one place per stop with best_choices.
2. Find a shorter visiting order to suggest with shortest_alternative.
3. Build the multi-stop Google Maps link with maps_url.
"""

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
    def objective(choices: tuple[Candidate, ...]) -> tuple[int, float]:
        # Use the personalized ranking order, including its reranking. Rank 0 has fit 1.0,
        # rank 1 has fit 0.8. The 0.2 gain pays for 0.2 / 0.15 ≈ 1.33 extra km.
        fit = sum(1 - candidate.rank / 5 for candidate in choices)
        distance = sum(leg_distances(tuple(candidate.coordinates for candidate in choices)))
        distinct_places = len({candidate.place_id for candidate in choices})
        return distinct_places, fit - DISTANCE_WEIGHT * distance

    # Empty stops stay in the itinerary but contribute neither fit nor distance.
    return max(product(*(group for group in groups if group)), key=objective)


def shortest_alternative(points: tuple[Coordinates, ...]) -> tuple[int, ...] | None:
    """Try every permutation of the stops to find the shortest visiting order.

    Return the shorter order if it saves at least 1 km or at least 20% of the
    original total distance. Otherwise return None to avoid suggesting a
    reorder for trivial savings.

    With latitude 0 and longitudes (0, 0.036, 0.018), the distance drops from
    about 6.00 km to 4.00 km. The 2.00 km savings exceed 1 km, so suggest a reorder.
    With longitudes (0, 0.0855, 0.081) at the same latitude, the distance drops
    from about 10.01 km to 9.51 km. The 0.50 km savings are below 1 km and 5% is
    below 20%, so keep the original order.
    """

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
