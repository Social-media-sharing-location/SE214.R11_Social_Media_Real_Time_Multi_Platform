from itertools import permutations

import pytest

from app.tools.itinerary_route import Candidate, best_choices, leg_distances, shortest_alternative


def test_selection_balances_personal_rank_and_distance():
    start = Candidate((0, 0), 0, "start")
    far = Candidate((0, 0.02), 0, "far")
    near = Candidate((0, 0.001), 0, "near")
    assert best_choices([[start], [far, near]]) == (start, near)
    lesser_fit = Candidate(near.coordinates, 1, "near")
    better_fit = Candidate((0, 0.01), 0, "better")
    assert best_choices([[start], [lesser_fit, better_fit]]) == (start, better_fit)


@pytest.mark.parametrize(
    ("positions", "offered"),
    [
        ((0, 0.01, 0.009), False),
        ((0, 0.01, 0.005), True),  # Over 20%, under 1 km
        ((0, 0.1, 0.09), True),  # Over 1 km, under 20%
        ((0, 0.01, 0.01), False),
    ],
)
def test_alternative_threshold(positions, offered):
    assert (shortest_alternative(tuple((0, lng) for lng in positions)) is not None) == offered


def test_alternative_is_the_shortest_open_path_and_default_can_be_optimal():
    points = ((0, 0), (0, 0.06), (0, 0.02), (0, 0.04))
    order = shortest_alternative(points)
    assert order is not None
    shortest = tuple(points[index] for index in order)
    assert sum(leg_distances(shortest)) == pytest.approx(min(sum(leg_distances(path)) for path in permutations(points)))
    assert shortest_alternative(shortest) is None
    assert shortest_alternative(((0, 0), (0, 0), (0, 0))) is None
