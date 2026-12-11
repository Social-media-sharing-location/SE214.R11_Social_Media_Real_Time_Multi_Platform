"""Exercise itinerary planning through the fake model and real service readers."""

import json

import pytest

from app.llm.fake import FakeChat
from tests.conftest import PLACE
from tests.helpers import answer, final_text, tool, turn

ARGS = {
    "areaId": "Q1",
    "stops": [
        {"activity": "học bài", "categoryId": "cafe"},
        {"activity": "ăn tối", "categoryId": "restaurant-food"},
        {"activity": "mua áo", "categoryId": "fashion-store"},
    ],
}
QUESTION = "Chiều nay ở Q1: học bài, ăn tối, mua áo"
MAPS = "https://www.google.com/maps/dir/?api=1"
ORIGINAL_URL = MAPS + "&origin=10.0%2C106.0&destination=10.0%2C106.01&waypoints=10.0%2C106.04"
SHORTEST_URL = MAPS + "&origin=10.0%2C106.0&destination=10.0%2C106.04&waypoints=10.0%2C106.01"


def _place(place_id, category, lng):
    return {
        **PLACE,
        "id": place_id,
        "name": place_id,
        "primaryCategoryId": category,
        "area": {"id": "hcm-quan-1", "name": "Quận 1"},
        "location": {"latitude": 10.0, "longitude": lng},
    }


@pytest.fixture
def catalog(monkeypatch, services):
    cafe = _place("cafe", "cafe", 106.0)
    food = _place("dinner", "restaurant-food", 106.04)
    shop = _place("shop", "fashion-store", 106.01)
    categories = {
        "cafe": [
            cafe | {"id": "other-cafe"},
            cafe,
            cafe | {"id": "closed", "businessStatus": "PERMANENTLY_CLOSED"},
            cafe | {"id": "temporary", "businessStatus": "TEMPORARILY_CLOSED"},
            cafe | {"id": "relocated", "businessStatus": "RELOCATED"},
            cafe | {"id": "inactive", "recordStatus": "INACTIVE"},
            cafe | {"id": "merged", "mergedIntoPlaceId": "cafe"},
            cafe | {"id": "no-coordinate", "location": {"latitude": 10.0}},
        ],
        "restaurant-food": [food],
        "fashion-store": [shop],
    }

    def handle(request):
        services.calls.append(request)
        params = request.url.params
        if request.url.path == "/api/areas":
            return services.reply([cafe["area"]])
        rows = categories[params["categoryId"]]
        if request.url.path == "/api/places":
            assert params["areaIds"] == "hcm-quan-1"
            return services.reply({"content": rows})
        assert request.url.path == "/api/recommendations"
        assert set(params) == {"categoryId", "placeIds", "limit"}
        assert params["limit"] == "5"
        ids = params["placeIds"].split(",")
        assert ids == (["other-cafe", "cafe"] if params["categoryId"] == "cafe" else [rows[0]["id"]])
        eligible = [row for row in rows if row["id"] in ids]
        if request.headers["X-User-Id"] == "personal-viewer":
            eligible.reverse()
        return services.reply({"items": [row | {"placeId": row["id"]} for row in eligible]})

    monkeypatch.setattr(services, "handle", handle)
    return categories


def test_itinerary_uses_caller_rank_in_q1_and_keeps_maps_out_of_model_text(app_client, services, catalog):
    text = "Học ở [cafe](/places/cafe) rồi ăn tối."
    model = FakeChat([tool("plan_itinerary", ARGS), answer(text + " " + ORIGINAL_URL)])
    with app_client(model) as client:
        events = turn(client, QUESTION, caller="personal-viewer")
    assert [name for name, _ in events] == ["status", "itinerary", "delta", "done"]
    plan = events[1][1]
    assert [stop["activity"] for stop in plan["stops"]] == ["học bài", "ăn tối", "mua áo"]
    places = [stop["place"] for stop in plan["stops"]]
    assert [place["categoryId"] for place in places] == ["cafe", "restaurant-food", "fashion-store"]
    assert {place["area"]["id"] for place in places} == {"hcm-quan-1"}
    assert [place["placeId"] for place in places] == ["cafe", "dinner", "shop"]
    assert plan["mapsUrl"] == ORIGINAL_URL
    assert plan["alternative"]["mapsUrl"] == SHORTEST_URL
    assert [stop["place"]["placeId"] for stop in plan["alternative"]["stops"]] == ["cafe", "shop", "dinner"]
    assert sum(plan["legKm"]) == pytest.approx(plan["totalKm"], abs=0.02)
    assert all(request.headers["X-User-Id"] == "personal-viewer" for request in services.calls)
    model_text = model.requests[1][0][-1].text
    assert "personal-viewer" not in model_text and "google.com" not in model_text
    assert final_text(events) == text


def test_itinerary_uses_distinct_places_for_repeated_categories(app_client, catalog):
    catalog["cafe"][0]["location"] = {"latitude": 10.0, "longitude": 106.02}
    stops = [*ARGS["stops"], {"activity": "uống cà phê", "categoryId": "cafe"}]
    model = FakeChat([tool("plan_itinerary", ARGS | {"stops": stops}), answer("Lịch đi chơi của bạn.")])

    with app_client(model) as client:
        events = turn(client, "Chiều nay ở Q1: học bài, ăn tối, mua áo, uống cà phê")

    plan = dict(events)["itinerary"]
    assert [stop["activity"] for stop in plan["stops"]] == [stop["activity"] for stop in stops]
    assert {stop["place"]["placeId"] for stop in plan["stops"]} == {"other-cafe", "cafe", "dinner", "shop"}
    assert len(plan["legKm"]) == 3


def test_missing_stop_keeps_the_remaining_route(app_client, catalog):
    catalog["restaurant-food"] = []
    model = FakeChat([tool("plan_itinerary", ARGS), answer("[cafe](/places/cafe). Chưa tìm được chỗ ăn tối.")])
    with app_client(model) as client:
        events = turn(client, QUESTION)
    plan = dict(events)["itinerary"]
    assert plan["stops"][1] == {"activity": "ăn tối", "categoryId": "restaurant-food", "place": None}
    assert json.loads(model.requests[1][0][-1].text)["itinerary"][1]["place"] is None
    assert [stop["place"]["placeId"] for stop in plan["stops"] if stop["place"]] == ["other-cafe", "shop"]
    assert plan["mapsUrl"] == MAPS + "&origin=10.0%2C106.0&destination=10.0%2C106.01"
    assert len(plan["legKm"]) == 1 and "alternative" not in plan
    assert "Chưa tìm được chỗ ăn tối" in final_text(events)


def test_missing_area_prompts_for_clarification(app_client, services):
    model = FakeChat([answer("Bạn muốn đi ở khu vực nào?")])
    with app_client(model) as client:
        events = turn(client, "Chiều nay mình muốn học bài rồi ăn tối.")
    assert [name for name, _ in events] == ["delta", "done"]
    assert final_text(events) == "Bạn muốn đi ở khu vực nào?"
    assert not services.calls
    assert "hỏi lại một câu ngắn và không gọi công cụ" in model.requests[0][0][0].text


@pytest.mark.parametrize(
    "args",
    [
        {"stops": ARGS["stops"]},
        {"areaId": "Q1"},
        ARGS | {"stops": ARGS["stops"][:1]},
        ARGS | {"stops": ARGS["stops"] + ARGS["stops"]},
        ARGS | {"stops": [*ARGS["stops"][:2], {"activity": "bơi", "categoryId": "pool"}]},
        ARGS | {"stops": [*ARGS["stops"][:2], {"activity": "a" * 61, "categoryId": "cafe"}]},
        ARGS | {"viewerLatitude": 10},
    ],
)
def test_invalid_itinerary_arguments_never_query_services(app_client, services, args):
    model = FakeChat([tool("plan_itinerary", args), answer("Bạn muốn đi ở khu vực nào?")])
    with app_client(model) as client:
        events = turn(client, "Giúp mình lên lịch đi chơi.")
    assert [name for name, _ in events] == ["status", "delta", "done"]
    assert json.loads(model.requests[1][0][-1].text) == {"error": "INVALID_TOOL_ARGUMENTS"}
    assert not services.calls
