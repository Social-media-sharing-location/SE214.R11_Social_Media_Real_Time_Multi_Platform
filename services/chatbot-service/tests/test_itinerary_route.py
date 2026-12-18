from app.tools.itinerary_route import Candidate, Option, route_options


def test_fit_nearby_and_fresh_use_distinct_strategies():
    groups = [
        [Candidate((0, 0), 0, "taste"), Candidate((0, 0.01), 1, "near"), Candidate((0, 0.02), 2, "fresh")],
        [Candidate((0, 0.01), 0, "food")],
        [Candidate((0, 0.02), 0, "shop")],
    ]

    assert route_options(groups) == [
        Option("taste", ("taste", "food", "shop")),
        Option("nearby", ("near", "food", "shop")),
        Option("fresh", ("fresh", "food", "shop")),
    ]
    assert route_options(groups, cold_start=True)[0].kind == "rated"


def test_distance_can_outweigh_a_rank_and_nearby_breaks_ties_by_fit():
    start = Candidate((0, 0), 0, "start")
    far = Candidate((0, 0.02), 0, "far")
    near = Candidate((0, 0.001), 2, "near")
    better_fit = Candidate((0, -0.001), 1, "better-fit")
    assert route_options([[start], [near, far, better_fit]]) == [
        Option("taste", ("start", "better-fit")),
        Option("fresh", ("start", "far")),
    ]


def test_duplicate_venue_sets_are_dropped_and_empty_slots_are_retained():
    first = Candidate((0, 0), 0, "first-cafe")
    second = Candidate((0, 0.02), 1, "second-cafe")
    choices = [first, second]
    options = route_options([choices, [], list(reversed(choices))])
    assert len(options) == 1
    assert set(options[0].place_ids) == {"first-cafe", None, "second-cafe"}
    assert options[0].place_ids[1] is None
    assert route_options([[first], [first]]) == []
    assert route_options([[first], [], []]) == []


def test_origin_changes_shortest_route():
    # FR-14: A to food is ~2 km and B to food is ~1 km. From A, reaching B adds ~3 km.
    first = Candidate((0, 0), 0, "a")
    second = Candidate((0, 0.027), 0, "b")
    food = Candidate((0, 0.018), 0, "food")
    groups = [[first, second], [food]]
    assert route_options(groups)[0].place_ids == ("b", "food")
    assert route_options(groups, origin=first.coordinates)[0].place_ids == ("a", "food")
