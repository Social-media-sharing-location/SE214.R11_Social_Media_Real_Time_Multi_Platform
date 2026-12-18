"""Nearby catalog discovery and NFR-06 / NFR-15 acceptance tests."""

import asyncio
import json
import logging
from unittest.mock import patch

import httpx
import pytest

from app.llm.fake import FakeChat
from app.safety.numbers import verify_numbers
from app.tools.base import PlaceFacts
from tests.conftest import CLOSED, OTHER, PLACE, FakePipeline
from tests.helpers import answer, tool

PATH = "/api/chatbot/messages"
QUESTION = "lấy các quán có vị trí gần tôi"
ORIGIN = {"latitude": 10.123456789, "longitude": 106.123456789}
OTHER_ORIGIN = {"latitude": 10.223456789, "longitude": 106.223456789}


def located(place, origin, offset=0):
    return {**place, "location": {**origin, "latitude": origin["latitude"] + offset}}


def catalog(monkeypatch, services, pages):
    def handle(request):
        services.calls.append(request)
        assert request.url.path == "/api/places"
        return services.reply({"content": pages[int(request.url.params["page"])]})

    monkeypatch.setattr(services, "handle", handle)


def payloads(response, name):
    assert response.status_code == 200
    return [
        json.loads(data.removeprefix("data: "))
        for frame in response.text.strip().split("\n\n")
        for event, data in [frame.split("\n", 1)]
        if event == f"event: {name}"
    ]


def test_nearby_cards_are_ranked_and_distance_is_grounded(app_client, services, monkeypatch):
    padding = [{**PLACE, "id": f"no-coordinates-{index}"} for index in range(98)]
    catalog(
        monkeypatch,
        services,
        [
            [located(OTHER, ORIGIN, 0.01079), located(CLOSED, ORIGIN), *padding],
            [located(PLACE, ORIGIN, 0.0027), located({**PLACE, "id": "far"}, OTHER_ORIGIN)],
        ],
    )
    prose = "[Mây](/places/cafe-a) cách 300 m, và [Lá](/places/cafe-b) cách 1,2 km."
    model = FakeChat([tool("search_places", {"nearMe": True, "categoryId": "cafe"}), answer(prose)])
    with app_client(model) as client:
        response = client.post(PATH, headers={"X-User-Id": "viewer"}, json={"message": QUESTION, "location": ORIGIN})

    cards = payloads(response, "places")[0]["places"]
    assert [(card["placeId"], card["distanceMeters"]) for card in cards] == [("cafe-a", 300), ("cafe-b", 1200)]
    assert "".join(delta["text"] for delta in payloads(response, "delta")) == prose
    assert payloads(response, "done")
    assert len(services.calls) == 2
    for index, request in enumerate(services.calls):
        assert request.headers["X-User-Id"] == "viewer"
        assert dict(request.url.params) == {"page": str(index), "size": "100", "categoryId": "cafe"}


def test_nearby_outside_radius_falls_back_to_six_and_bounds_reads(app_client, services, monkeypatch):
    pages = [
        [located({**PLACE, "id": f"p{page}-{i}"}, ORIGIN, 0.01 + (99 - i) / 10000) for i in range(100)]
        for page in range(3)
    ]
    catalog(monkeypatch, services, pages)
    prose = "Các quán này xa hơn bán kính bạn chọn."
    model = FakeChat([tool("search_places", {"nearMe": True, "radiusMeters": 500}), answer(prose)])
    with app_client(model) as client:
        response = client.post(PATH, headers={"X-User-Id": "viewer"}, json={"message": QUESTION, "location": ORIGIN})

    cards = payloads(response, "places")[0]["places"]
    assert len(cards) == 6
    distances = [card["distanceMeters"] for card in cards]
    assert distances == sorted(distances)
    assert distances[0] == 1100
    assert json.loads(model.requests[1][0][-1].text)["outsideRadius"] is True
    assert len(services.calls) == 3


def test_nearby_without_location_asks_for_area(app_client, services):
    prose = "Bạn muốn tìm quán ở khu vực nào?"
    model = FakeChat([tool("search_places", {"nearMe": True}), answer(prose)])
    with app_client(model) as client:
        response = client.post(PATH, headers={"X-User-Id": "viewer"}, json={"message": QUESTION})
    assert json.loads(model.requests[1][0][-1].text) == {"error": "LOCATION_UNAVAILABLE"}
    assert "LOCATION_UNAVAILABLE" in model.requests[0][0][0].text
    assert payloads(response, "delta") == [{"text": prose}]
    assert payloads(response, "done")
    assert not services.calls


def test_nearby_with_only_a_place_a_thousand_kilometers_away_returns_no_cards(app_client, services, monkeypatch):
    hanoi = {"latitude": 21.0285, "longitude": 105.8542}
    catalog(monkeypatch, services, [[located(PLACE, hanoi, -9)]])
    prose = "Chưa có dữ liệu địa điểm quanh bạn, bạn có thể nêu một khu vực muốn tìm."
    model = FakeChat([tool("search_places", {"nearMe": True}), answer(prose)])
    with app_client(model) as client:
        response = client.post(PATH, headers={"X-User-Id": "viewer"}, json={"message": QUESTION, "location": hanoi})

    assert all(not event["places"] for event in payloads(response, "places"))
    assert json.loads(model.requests[1][0][-1].text) == {
        "places": [],
        "reviews": [],
        "emptyReason": "NO_PLACES_NEARBY",
    }
    assert "NO_PLACES_NEARBY" in model.requests[0][0][0].text
    assert payloads(response, "delta") == [{"text": prose}]
    assert payloads(response, "done")


def test_nearby_fallback_keeps_a_place_ten_kilometers_away_and_excludes_farther_places(
    app_client, services, monkeypatch
):
    catalog(monkeypatch, services, [[located(OTHER, ORIGIN, 0.28), located(PLACE, ORIGIN, 0.09)]])
    model = FakeChat([tool("search_places", {"nearMe": True}), answer("Quán này nằm ngoài bán kính tìm kiếm.")])
    with app_client(model) as client:
        response = client.post(PATH, headers={"X-User-Id": "viewer"}, json={"message": QUESTION, "location": ORIGIN})

    cards = payloads(response, "places")[0]["places"]
    assert [(card["placeId"], card["distanceMeters"]) for card in cards] == [("cafe-a", 10_000)]
    assert json.loads(model.requests[1][0][-1].text)["outsideRadius"] is True
    assert payloads(response, "done")


@pytest.mark.parametrize(
    "location_json",
    [
        '{"latitude": 90.01, "longitude": 0}',
        '{"latitude": 0, "longitude": -180.01}',
        '{"latitude": "10", "longitude": 20}',
        '{"latitude": 10}',
        '{"latitude": true, "longitude": 20}',
        '{"latitude": 1e309, "longitude": 20}',
    ],
)
def test_invalid_location_returns_422(app_client, location_json):
    model = FakeChat([])
    with app_client(model) as client:
        response = client.post(
            PATH,
            headers={"X-User-Id": "viewer", "Content-Type": "application/json"},
            content=f'{{"message": {json.dumps(QUESTION)}, "location": {location_json}}}',
        )
    assert response.status_code == 422
    assert all("input" not in error for error in response.json()["detail"])
    assert not model.requests


def test_concurrent_locations_stay_out_of_model_events_logs_and_redis(app_client, services, redis, monkeypatch, caplog):
    catalog(monkeypatch, services, [[located(PLACE, ORIGIN, 0.001), located(OTHER, OTHER_ORIGIN, 0.001)]])
    ready = asyncio.Event()

    class ParallelChat(FakeChat):
        async def chat(self, messages, tools):
            self.requests.append((list(messages), list(tools)))
            if messages[-1].role == "user":
                # Both turns enter the same model before either executes the command.
                if len(self.requests) == 2:
                    ready.set()
                await asyncio.wait_for(ready.wait(), timeout=2)
                return tool("search_places", {"nearMe": True})
            return answer("Mình tìm được quán gần bạn.")

    model = ParallelChat([])

    async def send_both(app):
        async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
            requests = [
                client.post(PATH, headers={"X-User-Id": caller}, json={"message": QUESTION, "location": origin})
                for caller, origin in [("viewer", ORIGIN), ("friend", OTHER_ORIGIN)]
            ]
            return await asyncio.gather(*requests)

    caplog.set_level(logging.DEBUG)
    redis_writes = []
    incrby = FakePipeline.incrby

    def record_write(pipeline, key, value):
        redis_writes.append((key, value))
        return incrby(pipeline, key, value)

    monkeypatch.setattr(FakePipeline, "incrby", record_write)
    with app_client(model) as client, patch.object(redis, "lock", wraps=redis.lock) as locks:
        responses = asyncio.run(send_both(client.app))
    found = [[card["placeId"] for card in payloads(response, "places")[0]["places"]] for response in responses]
    assert found == [["cafe-a"], ["cafe-b"]]
    assert len(redis.values) == len(redis_writes) == 2
    surfaces = repr(
        (
            model.requests,
            [response.text for response in responses],
            [record.__dict__ for record in caplog.records],
            redis_writes,
            redis.values,
            redis.expiries,
            locks.call_args_list,
            [str(call.url) for call in services.calls],
        )
    )
    for origin in (ORIGIN, OTHER_ORIGIN):
        for coordinate in origin.values():
            assert str(coordinate) not in surfaces
    assert "latitude" not in surfaces and "longitude" not in surfaces


@pytest.mark.parametrize(("claim", "kept"), [("1,3 km", True), ("1,4 km", True), ("1,5 km", False), ("900 m", False)])
def test_distance_prose_may_round_by_fifty_meters(claim, kept):
    place = PlaceFacts(place_id="cafe-a", name="Mây", rating=4.3, review_count=12, distance_meters=1350)
    prose = f"[Mây](/places/cafe-a) cách {claim}."
    answer_text, _ = verify_numbers("quán gần tôi", prose, [place])
    assert (claim in answer_text) is kept
