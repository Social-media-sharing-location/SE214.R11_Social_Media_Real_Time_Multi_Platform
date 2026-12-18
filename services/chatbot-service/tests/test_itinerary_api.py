"""Exercise itinerary planning through the fake model and real service readers."""

import json
from dataclasses import replace
from types import SimpleNamespace

import httpx
import pytest

from app.agent.itinerary_answer import itinerary_answer
from app.llm.base import ToolCall
from app.llm.fake import FakeChat
from app.tools.base import PlaceFacts
from app.tools.itinerary_result import Choice, ItineraryResult, Stop
from app.tools.itinerary_route import Option
from tests.conftest import PLACE
from tests.helpers import answer, final_text, tool, turn

CAFE = {"activity": "học bài", "categoryId": "cafe", "named": True, "time": "14:00"}
FOOD = {"activity": "ăn tối", "categoryId": "restaurant-food", "named": True}
SHOP = {"activity": "mua áo", "categoryId": "fashion-store", "named": True}
ARGS = {"areaId": "Q1", "stops": [CAFE, FOOD, SHOP]}
QUESTION = "Chiều nay ở Q1: học bài, ăn tối, mua áo"


def _place(place_id, category, lng, **fields):
    return {
        **PLACE,
        "id": place_id,
        "name": place_id,
        "primaryCategoryId": category,
        "area": {"id": "hcm-quan-1", "name": "Quận 1"},
        "location": {"latitude": 10.0, "longitude": lng},
        **fields,
    }


@pytest.fixture
def catalog(monkeypatch, services):
    cafe = _place("study", "cafe", 106.0, name="Cà phê [Góc] (yên tĩnh)", priceLevel="MODERATE")
    food = _place("dinner", "restaurant-food", 106.01, priceLevel="UPSCALE")
    shop = _place("shop", "fashion-store", 106.02, priceLevel="MODERATE")
    categories = {
        "cafe": [
            cafe,
            _place("near-cafe", "cafe", 106.01, priceLevel="BUDGET", rating=4.7),
            _place("fresh-cafe", "cafe", 106.015, rating=4.2),
            cafe | {"id": "closed", "businessStatus": "PERMANENTLY_CLOSED"},
            cafe | {"id": "temporary", "businessStatus": "TEMPORARILY_CLOSED"},
            cafe | {"id": "relocated", "businessStatus": "RELOCATED"},
            cafe | {"id": "inactive", "recordStatus": "INACTIVE"},
            cafe | {"id": "merged", "mergedIntoPlaceId": "study"},
            cafe | {"id": "no-coordinate", "location": {"latitude": 10.0}},
        ],
        "restaurant-food": [food],
        "fashion-store": [shop],
    }
    state = SimpleNamespace(categories=categories, cold=False, unavailable=False)

    def handle(request):
        services.calls.append(request)
        params = request.url.params
        if request.url.path == "/api/areas":
            return services.reply([cafe["area"], {"id": "hcm-thu-duc", "name": "TP. Thủ Đức"}])
        rows = categories[params["categoryId"]]
        if request.url.path == "/api/places":
            assert params.get("areaIds", "hcm-quan-1") in {"hcm-quan-1", "hcm-thu-duc"}
            return services.reply({"content": rows})
        assert request.url.path == "/api/recommendations"
        assert set(params) == {"categoryId", "placeIds", "limit", "storedOnly"}
        assert params["storedOnly"] == "true"  # no review analysis while the user waits
        assert params["limit"] == "5"
        if state.unavailable:
            return httpx.Response(503)
        ids = params["placeIds"].split(",")
        assert not {"closed", "temporary", "relocated", "inactive", "merged", "no-coordinate"}.intersection(ids)
        eligible = [row for row in rows if row["id"] in ids]
        items = [row | {"placeId": row["id"]} for row in eligible[:1]]
        return services.reply({"coldStart": state.cold, "items": items})

    monkeypatch.setattr(services, "handle", handle)
    return state


def test_itinerary_uses_one_model_call_with_usage_quota_and_safe_links(app_client, redis, services, catalog):
    model = FakeChat([tool("plan_itinerary", ARGS)])
    with app_client(model) as client:
        events = turn(client, QUESTION, caller="personal-viewer")
    assert [name for name, _ in events] == ["status", "itinerary", "delta", "done"]
    assert len(model.requests) == 1
    assert dict(events)["done"]["usage"] == {"promptTokens": 15, "completionTokens": 5, "totalTokens": 20}
    assert sum(redis.values.values()) == 20
    assert not redis.active

    plan = dict(events)["itinerary"]
    assert set(plan) == {"areaName", "startsNearUser", "stops", "options", "notes"}
    assert plan["startsNearUser"] is False
    assert plan["areaName"] == "Quận 1"
    assert plan["notes"] == []
    assert [stop["activity"] for stop in plan["stops"]] == ["học bài", "ăn tối", "mua áo"]
    assert [stop["time"] for stop in plan["stops"]] == ["14:00", None, None]
    assert [stop["suggested"] for stop in plan["stops"]] == [False, False, False]
    assert [choice["placeId"] for choice in plan["stops"][0]["choices"]] == ["study", "near-cafe", "fresh-cafe"]
    assert plan["stops"][0]["choices"][0]["latitude"] == 10.0
    assert plan["stops"][0]["choices"][0]["longitude"] == 106.0
    assert plan["options"] == [
        {"kind": "taste", "placeIds": ["study", "dinner", "shop"]},
        {"kind": "nearby", "placeIds": ["near-cafe", "dinner", "shop"]},
        {"kind": "fresh", "placeIds": ["fresh-cafe", "dinner", "shop"]},
    ]
    assert all(request.headers["X-User-Id"] == "personal-viewer" for request in services.calls)
    assert r"[Cà phê \[Góc\] (yên tĩnh)](/places/study)" in final_text(events)
    assert "giờ mở cửa" in final_text(events) and "có thể bỏ" not in final_text(events)


@pytest.mark.parametrize(
    ("question", "args", "area_name"),
    [
        ("lên lịch quanh đây", {"nearMe": True}, "Gần bạn"),
        ("lên lịch đi chơi với bạn thân", {"nearMe": True}, "Gần bạn"),
        ("Plan an outing in District 1 from my location", {"nearMe": True, "areaId": "Q1"}, "Quận 1"),
    ],
)
def test_itinerary_can_start_near_user(app_client, services, catalog, question, args, area_name):
    origin = {"latitude": 10.00012345, "longitude": 106.00012345}
    model = FakeChat([tool("plan_itinerary", args)] * 2)
    with app_client(model) as client:
        waiting = turn(client, question)
        assert [name for name, _ in waiting] == ["status", "location_required", "done"]
        assert not services.calls
        response = client.post(
            "/api/chatbot/messages", headers={"X-User-Id": "viewer"}, json={"message": question, "location": origin}
        )
    assert response.status_code == 200
    frames = [frame for frame in response.text.split("\n\n") if frame.startswith("event: itinerary")]
    (frame,) = frames
    plan = json.loads(frame.split("\n")[1].removeprefix("data: "))
    assert plan["startsNearUser"] is True
    assert plan["areaName"] == area_name
    assert plan["options"]
    assert all(choice["distanceMeters"] % 50 == 0 for stop in plan["stops"] for choice in stop["choices"])
    assert "vị trí hiện tại của bạn" in response.text or "your current location" in response.text
    if "areaId" in args:
        assert all(
            request.url.params.get("areaIds") == "hcm-quan-1"
            for request in services.calls
            if request.url.path == "/api/places"
        )
    else:
        assert all("areaIds" not in request.url.params for request in services.calls)
    for coordinate in origin.values():
        assert str(coordinate) not in response.text
        assert str(coordinate) not in repr(model.requests)
        assert all(str(coordinate) not in str(request.url) for request in services.calls)


@pytest.mark.parametrize(("longitude", "expected"), [(105.93, "hơn 5 km"), (104.0, "30 km")])
def test_itinerary_nearby_fallback_and_empty(app_client, catalog, longitude, expected):
    model = FakeChat([tool("plan_itinerary", {"nearMe": True})])
    with app_client(model) as client:
        response = client.post(
            "/api/chatbot/messages",
            headers={"X-User-Id": "viewer"},
            json={"message": "lên lịch quanh đây", "location": {"latitude": 10.0, "longitude": longitude}},
        )
    assert expected in response.text
    assert ('"options": []' in response.text) is (longitude == 104.0)


def test_itinerary_with_denied_location_asks_for_an_area(app_client, services):
    model = FakeChat([tool("plan_itinerary", {"nearMe": True})])
    with app_client(model) as client:
        response = client.post(
            "/api/chatbot/messages",
            headers={"X-User-Id": "viewer"},
            json={"message": "lên lịch đi chơi với bạn thân", "locationDenied": True},
        )
    assert len(model.requests) == 1
    assert "location_required" not in response.text
    assert "cho phép Vị trí" in response.text and "tên quận" in response.text
    assert not services.calls


@pytest.mark.parametrize(
    ("question", "args", "expected", "suggested"),
    [
        (
            "học bài rồi thư giãn chỗ mát mẻ ở Thủ Đức",
            {
                "areaId": "Thủ Đức",
                "stops": [CAFE, {"activity": "thư giãn", "categoryId": "cafe", "named": False}],
            },
            ["cafe", "restaurant-food", "fashion-store"],
            [False, True, True],
        ),
        (
            # A vague activity must not take the restaurant that the user named after it.
            "cà phê, thư giãn, ăn tối ở Q1",
            ARGS | {"stops": [CAFE, {"activity": "thư giãn", "categoryId": "cafe", "named": False}, FOOD]},
            ["cafe", "fashion-store", "restaurant-food"],
            [False, True, False],
        ),
        (
            # The named café keeps its category even when a vague one comes first.
            "thư giãn rồi cà phê ở Q1",
            ARGS | {"stops": [{"activity": "thư giãn", "categoryId": "cafe", "named": False}, CAFE]},
            ["restaurant-food", "cafe", "fashion-store"],
            [True, False, True],
        ),
        (
            "cà phê sáng, ăn trưa, mua áo, cà phê tối ở Q1",
            ARGS | {"stops": [CAFE | {"activity": "cà phê sáng"}, FOOD, SHOP, CAFE | {"activity": "cà phê tối"}]},
            ["cafe", "restaurant-food", "fashion-store", "cafe"],
            [False, False, False, False],
        ),
        (
            "xem phim rồi ăn tối ở Q1",
            ARGS | {"stops": [FOOD], "unsupported": ["xem phim"], "leftOut": ["cà phê tối"]},
            ["restaurant-food", "cafe", "fashion-store"],
            [False, True, True],
        ),
        (
            "đi chơi với người yêu ở Quận 1",
            ARGS | {"stops": []},
            ["cafe", "restaurant-food", "fashion-store"],
            [True, True, True],
        ),
    ],
)
def test_stop_rules_and_omission_notes(app_client, catalog, question, args, expected, suggested):
    model = FakeChat([tool("plan_itinerary", args)])
    with app_client(model) as client:
        events = turn(client, question)
    plan = dict(events)["itinerary"]
    assert [stop["categoryId"] for stop in plan["stops"]] == expected
    assert [stop["suggested"] for stop in plan["stops"]] == suggested
    label_by_category = {"cafe": "Cà phê", "restaurant-food": "Ăn uống", "fashion-store": "Dạo mua sắm"}
    for stop in plan["stops"]:
        if stop["suggested"]:
            assert stop["activity"] == label_by_category[stop["categoryId"]]
    for option in plan["options"]:
        assert len(set(option["placeIds"])) == len(expected)
    assert [note["code"] for note in plan["notes"]] == [
        code for field, code in (("unsupported", "UNSUPPORTED_ACTIVITY"), ("leftOut", "LEFT_OUT")) if field in args
    ]
    for note in plan["notes"]:
        assert note["items"][0] in final_text(events)
    assert ("có thể bỏ" in final_text(events)) is any(suggested)


def _stop(activity, category="restaurant-food", named=True):
    return {"activity": activity, "categoryId": category, "named": named}


@pytest.mark.parametrize(
    ("stops", "unsupported", "activities", "notes"),
    [
        # Arguments seen from Gemini on 18/12/2026: the unsupported activity is listed and also sent as a restaurant.
        (
            [_stop("xem phim"), _stop("đi ăn")],
            ["xem phim"],
            ["đi ăn", "Cà phê", "Dạo mua sắm"],
            [("UNSUPPORTED_ACTIVITY", ["xem phim"])],
        ),
        # The model forgot to list them: the server still refuses to map them to a venue.
        (
            [_stop("đá bóng"), _stop("ra công viên", "cafe", False)],
            [],
            ["Cà phê", "Ăn uống", "Dạo mua sắm"],
            [("UNSUPPORTED_ACTIVITY", ["đá bóng", "ra công viên"])],
        ),
        # One note per activity, and tea is a supported drink even when the model says otherwise.
        (
            [FOOD, _stop("ra công viên")],
            ["công viên", "uống trà"],
            ["ăn tối", "Cà phê", "Dạo mua sắm"],
            [("UNSUPPORTED_ACTIVITY", ["công viên"]), ("LEFT_OUT", ["uống trà"])],
        ),
        # named=false on a stop whose label says café: it stays, because the user did ask for it.
        (
            [CAFE | {"activity": "cà phê sáng"}, FOOD, SHOP, _stop("cà phê tối", "cafe", False)],
            [],
            ["cà phê sáng", "ăn tối", "mua áo", "cà phê tối"],
            [],
        ),
        # A vague fourth activity has no free category: say so instead of dropping it silently.
        (
            [CAFE, FOOD, SHOP, _stop("thư giãn", "cafe", False)],
            [],
            ["học bài", "ăn tối", "mua áo"],
            [("LEFT_OUT", ["thư giãn"])],
        ),
    ],
)
def test_server_corrects_the_models_stops(app_client, catalog, stops, unsupported, activities, notes):
    model = FakeChat([tool("plan_itinerary", ARGS | {"stops": stops, "unsupported": unsupported})])
    with app_client(model) as client:
        events = turn(client, QUESTION)
    plan = dict(events)["itinerary"]
    assert [stop["activity"] for stop in plan["stops"]] == activities
    assert [(note["code"], note["items"]) for note in plan["notes"]] == notes
    for _, items in notes:
        assert all(item in final_text(events) for item in items)


@pytest.mark.parametrize(
    ("budget", "expected"),
    [(100_000, ["near-cafe"]), (100_001, ["study", "near-cafe"]), (1_000_001, ["study", "near-cafe"])],
)
def test_budget_filters_known_prices_and_marks_categories_with_no_match(app_client, catalog, budget, expected):
    model = FakeChat([tool("plan_itinerary", ARGS | {"budgetPerPerson": budget})])
    with app_client(model) as client:
        events = turn(client, QUESTION)
    plan = dict(events)["itinerary"]
    assert [choice["placeId"] for choice in plan["stops"][0]["choices"]] == expected
    assert plan["stops"][1]["choices"][0]["placeId"] == "dinner"
    over_budget = {100_000: ["ăn tối", "mua áo"], 100_001: ["ăn tối"], 1_000_001: []}[budget]
    assert plan["notes"] == ([{"code": "BUDGET_NOT_MET", "items": over_budget}] if over_budget else [])


@pytest.mark.parametrize("outage", [True, False])
def test_catalog_fills_to_five_by_rating_then_review_count(app_client, catalog, outage):
    catalog.cold = not outage
    catalog.unavailable = outage
    cafe = catalog.categories["cafe"]
    cafe.extend(
        [
            cafe[0] | {"id": "unrated", "rating": None, "reviewCount": 900},
            cafe[0] | {"id": "many-reviews", "rating": 4.3, "reviewCount": 30},
            cafe[0] | {"id": "less-reviewed", "rating": 4.3, "reviewCount": 1},
        ]
    )
    model = FakeChat([tool("plan_itinerary", ARGS)])
    with app_client(model) as client:
        plan = dict(turn(client, QUESTION))["itinerary"]
    assert plan["options"][0]["kind"] == ("taste" if outage else "rated")
    expected = ["near-cafe", "many-reviews", "study"] if outage else ["study", "near-cafe", "many-reviews"]
    ids = [choice["placeId"] for choice in plan["stops"][0]["choices"]]
    assert ids == [*expected, "less-reviewed", "fresh-cafe"]


@pytest.mark.parametrize("available", [("cafe", "fashion-store"), ("cafe",), ()])
def test_missing_choices_and_empty_area(app_client, catalog, available):
    missing = []
    for stop in ARGS["stops"]:
        if stop["categoryId"] not in available:
            catalog.categories[stop["categoryId"]] = []
            missing.append(stop["activity"])
    model = FakeChat([tool("plan_itinerary", ARGS)])
    with app_client(model) as client:
        events = turn(client, QUESTION)
    plan = dict(events)["itinerary"]
    assert plan["stops"][1] == {
        "activity": FOOD["activity"],
        "categoryId": FOOD["categoryId"],
        "suggested": False,
        "time": None,
        "choices": [],
    }
    assert plan["notes"] == [{"code": "NO_PLACE", "items": missing}]
    if len(available) < 2:
        assert plan["options"] == []
        assert "thử khu vực khác" in final_text(events)
        # Nothing to choose: no remark about suggested stops, opening hours or each missing place.
        assert "giờ mở cửa" not in final_text(events) and "Chưa tìm được" not in final_text(events)
    else:
        assert plan["options"]
        assert all(option["placeIds"][1] is None for option in plan["options"])


def test_english_answer_and_suggested_labels(app_client, catalog):
    model = FakeChat([tool("plan_itinerary", ARGS | {"stops": []})])
    with app_client(model) as client:
        events = turn(client, "Plan an itinerary in District 1.")
    assert [stop["activity"] for stop in dict(events)["itinerary"]["stops"]] == ["Coffee", "Food", "Shopping"]
    assert "options in Quận 1" in final_text(events)
    assert "check before you go" in final_text(events)


def test_tools_in_same_step_return_results_to_the_model_without_viewer_coordinates(app_client, catalog, services):
    itinerary = tool("plan_itinerary", ARGS)
    calls = (*itinerary.message.calls, ToolCall("search", "search_places", {"categoryId": "cafe"}))
    model = FakeChat(
        [
            replace(itinerary, message=replace(itinerary.message, calls=calls)),
            answer("[Cà phê](/places/study) ở Quận 1."),
        ]
    )
    body = {"message": QUESTION, "location": {"latitude": 10.123456, "longitude": 106.987654}}
    with app_client(model) as client:
        response = client.post("/api/chatbot/messages", json=body, headers={"X-User-Id": "viewer"})
    assert len(model.requests) == 2
    assert "event: itinerary" in response.text and "event: done" in response.text
    tool_messages = model.requests[1][0][-2:]
    model_payload = json.loads(tool_messages[0].text)["itinerary"]
    assert set(model_payload["stops"][0]["choices"][0]) == {"placeId", "name"}
    for coordinate in ("10.123456", "106.987654"):
        assert coordinate not in response.text and coordinate not in repr(model.requests)
        assert all(coordinate not in str(request.url) for request in services.calls)


def test_unresolved_area_prompts_for_clarification(app_client, catalog):
    model = FakeChat([tool("plan_itinerary", ARGS | {"areaId": "unknown"}), answer("Bạn muốn đi ở khu vực nào?")])
    with app_client(model) as client:
        events = turn(client, QUESTION)
    assert [name for name, _ in events] == ["status", "delta", "done"]
    assert json.loads(model.requests[1][0][-1].text) == {"error": "UNKNOWN_OR_AMBIGUOUS_AREA"}


@pytest.mark.parametrize(
    ("args", "field"),
    [
        (ARGS | {"stops": ARGS["stops"] + ARGS["stops"]}, "stops"),
        (ARGS | {"stops": [CAFE | {"categoryId": "pool"}]}, "stops.0.categoryId"),
        (ARGS | {"stops": [CAFE | {"activity": "a" * 61}]}, "stops.0.activity"),
        (ARGS | {"stops": [CAFE | {"time": "24:00"}]}, "stops.0.time"),
        (ARGS | {"budgetPerPerson": 0}, "budgetPerPerson"),
        (ARGS | {"viewerLatitude": 10}, "arguments"),
    ],
)
def test_invalid_itinerary_arguments_never_query_services(app_client, services, args, field):
    model = FakeChat([tool("plan_itinerary", args), answer("Bạn muốn đi ở khu vực nào?")])
    with app_client(model) as client:
        events = turn(client, "Giúp mình lên lịch đi chơi.")
    assert [name for name, _ in events] == ["status", "delta", "done"]
    rejected = json.loads(model.requests[1][0][-1].text)
    assert (rejected["error"], rejected["field"]) == ("INVALID_TOOL_ARGUMENTS", field)
    assert not services.calls


def test_itinerary_without_an_area_asks_for_the_location(app_client, services):
    with app_client(FakeChat([tool("plan_itinerary", {"stops": ARGS["stops"]})])) as client:
        events = turn(client, "Giúp mình lên lịch đi chơi.")
    assert [name for name, _ in events] == ["status", "location_required", "done"]
    assert not services.calls


@pytest.mark.parametrize(
    ("area", "near", "vietnamese", "expected"),
    [
        ("Gần bạn", True, True, "lựa chọn gần bạn."),
        ("Near you", True, False, "option near you."),
        ("Quận 1", True, True, "lựa chọn ở Quận 1."),
        ("Quận 1", False, False, "option in Quận 1."),
    ],
)
def test_answer_reads_naturally_for_an_area_and_for_the_users_surroundings(area, near, vietnamese, expected):
    choices = [Choice(PlaceFacts(place_id=key, name=key, rating=None, review_count=0), (10.0, 106.0)) for key in "ab"]
    stops = [Stop("x", "cafe", False, None, [choice]) for choice in choices]
    result = ItineraryResult(area, stops, [Option("nearby", ("a", "b"))], [], starts_near_user=near)
    assert expected in itinerary_answer(result, vietnamese=vietnamese)
