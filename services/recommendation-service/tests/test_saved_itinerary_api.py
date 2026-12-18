"""Saved itinerary HTTP and migration coverage on the PostgreSQL test database."""

from concurrent.futures import ThreadPoolExecutor
from threading import Barrier
from types import SimpleNamespace

import httpx
import pytest
from alembic.config import Config
from fastapi.testclient import TestClient
from sqlalchemy import inspect, select

from alembic import command
from app.config import SERVICE_ROOT
from app.itineraries.catalog import PostItineraryCatalog
from app.main import create_app
from app.models import SavedItinerary
from tests.test_recommendation_api import FakePlaces, FakeRelationships, _place, _review

ROOT = "/api/recommendations/itineraries"
BODY = {
    "title": "  Cuối tuần  ",
    "areaName": "  Quận 1  ",
    "stops": [
        {"activity": "  Học bài  ", "time": "14:00", "placeId": "cafe"},
        {"activity": "Ăn tối", "time": None, "placeId": "dinner"},
    ],
}


@pytest.fixture
def harness(sessions, settings, extractor, embeddings, post_service):
    places = FakePlaces()
    places.rows = [
        _place("cafe", _review("review", author="private-author"), address="8 Nguyễn Huệ", price_level="BUDGET"),
        _place("dinner", category="restaurant-food"),
        _place("shop", category="fashion-store"),
    ]
    unavailable: set[str] = set()

    def detail(request: httpx.Request) -> httpx.Response:
        assert request.url.path.startswith("/api/places/")
        assert request.headers["X-User-Id"] in {"owner", "other"}
        key = request.url.path.rsplit("/", 1)[1]
        if key in unavailable:
            return httpx.Response(503)
        for place in places.rows:
            if place.place_id == key:
                row = place.model_dump(by_alias=True, mode="json")
                row.update(
                    id=place.place_id,
                    primaryCategoryId=place.category_id,
                    location={"address": place.address, "latitude": place.latitude, "longitude": place.longitude},
                )
                return httpx.Response(200, json={"success": True, "data": row})
        return httpx.Response(404)

    with httpx.Client(transport=httpx.MockTransport(detail)) as http:
        app = create_app(
            settings,
            ai=(extractor, embeddings),
            post_service=post_service,
            place_input=places,
            relationships=FakeRelationships(),
            itinerary_catalog=PostItineraryCatalog(http, lambda: "http://post.invalid"),
        )
        with TestClient(app) as client:
            yield SimpleNamespace(client=client, places=places, sessions=sessions, unavailable=unavailable)


def _request(harness, method, path="", *, owner="owner", body=None, status=200):
    headers = {"X-User-Id": owner} if owner is not None else {}
    response = harness.client.request(method, ROOT + path, headers=headers, json=body)
    assert response.status_code == status, response.text
    assert response.headers["Cache-Control"] == "private, no-store"
    assert response.json()["success"] is (status < 400)
    assert "timestamp" in response.json()
    return response.json()


def _create(harness, **overrides):
    return _request(harness, "POST", body=BODY | overrides, status=201)["data"]


def test_crud_pagination_and_ownership(harness):
    first = _create(harness)
    second = _create(harness, title="Lịch thứ hai")
    path = f"/{first['id']}"
    assert first["title"] == "Cuối tuần" and first["areaName"] == "Quận 1"
    assert first["startsNearUser"] is False
    assert first["createdAt"] == first["updatedAt"]
    assert first["stops"][0] == {
        "activity": "Học bài",
        "time": "14:00",
        "placeId": "cafe",
        "name": "Cafe",
        "categoryId": "cafe",
        "available": True,
        "address": "8 Nguyễn Huệ",
        "latitude": 10.0072,
        "longitude": 106.0,
        "priceLevel": "BUDGET",
        "rating": 4.5,
    }
    assert _request(harness, "GET", "?limit=1")["data"] == [second]
    assert _request(harness, "GET", "?limit=1&offset=1")["data"] == [first]
    assert _request(harness, "GET", owner="other")["data"] == []
    for method, body in (("GET", None), ("PUT", BODY), ("DELETE", None)):
        _request(harness, method, path, owner="other", body=body, status=404)
    _request(harness, "GET", owner=None, status=401)
    _request(harness, "GET", "?limit=51", status=400)
    _request(harness, "GET", "?offset=-1", status=400)
    changed = _request(
        harness, "PUT", path, body=BODY | {"title": "Lịch mới", "areaName": "Thủ Đức", "stops": BODY["stops"][::-1]}
    )["data"]
    assert changed["createdAt"] == first["createdAt"] and changed["updatedAt"] >= first["updatedAt"]
    assert changed["title"] == "Lịch mới" and changed["areaName"] == "Thủ Đức"
    assert [stop["placeId"] for stop in changed["stops"]] == ["dinner", "cafe"]
    assert _request(harness, "GET", path)["data"] == changed
    assert "data" not in _request(harness, "DELETE", path)
    _request(harness, "GET", path, status=404)
    _request(harness, "DELETE", path, status=404)


def test_saves_location_start_without_location_or_distance(harness):
    created = _create(harness, startsNearUser=True)
    path = f"/{created['id']}"
    assert created["startsNearUser"] is True
    assert _request(harness, "GET", path)["data"] == created
    assert all("distanceMeters" not in stop for stop in created["stops"])
    revised = _request(harness, "PUT", path, body=BODY | {"startsNearUser": True, "stops": BODY["stops"][::-1]})
    assert revised["data"]["startsNearUser"] is True
    _request(harness, "POST", body=BODY | {"startsNearUser": True, "location": {"latitude": 10}}, status=400)


@pytest.mark.parametrize(
    "overrides",
    [
        {"title": " "},
        {"title": "a" * 121},
        {"areaName": "a" * 121},
        {"stops": BODY["stops"][:1]},
        {"stops": [BODY["stops"][0]] * 2},
        {"stops": [BODY["stops"][0] | {"time": "24:00"}, BODY["stops"][1]]},
        {"stops": [BODY["stops"][0] | {"activity": "a" * 61}, BODY["stops"][1]]},
        {"stops": [BODY["stops"][0] | {"latitude": 10.0}, BODY["stops"][1]]},
        {"ownerId": "spoofed"},
    ],
)
def test_rejects_invalid_and_unknown_input_fields(harness, overrides):
    _request(harness, "POST", body=BODY | overrides, status=400)


@pytest.mark.parametrize(
    "changes",
    [
        {"business_status": "PERMANENTLY_CLOSED"},
        {"record_status": "INACTIVE"},
        {"merged_into_place_id": "shop"},
    ],
)
def test_inactive_venues_fall_back_to_snapshots(harness, changes):
    saved = _create(harness)
    path = f"/{saved['id']}"
    cafe = harness.places.rows[0]
    harness.places.rows[0] = cafe.model_copy(update={"name": "Tên mới", "rating": 3.2})
    assert _request(harness, "GET", path)["data"]["stops"][0]["name"] == "Tên mới"
    harness.places.rows[0] = cafe.model_copy(update=changes | {"name": "Tên đã đổi"})
    stop = _request(harness, "GET", path)["data"]["stops"][0]
    assert stop["available"] is False and stop["name"] == "Cafe" and stop["categoryId"] == "cafe"
    assert all(stop[field] is None for field in ("address", "latitude", "longitude", "priceLevel", "rating"))
    assert "không còn hoạt động" in _request(harness, "POST", body=BODY, status=400)["message"]
    changed = _request(harness, "PUT", path, body=BODY | {"title": "Đổi tên"})["data"]
    assert changed["stops"][0] == stop


def test_replacement_rejects_new_closed_and_missing_venues(harness):
    saved = _create(harness)
    path = f"/{saved['id']}"
    harness.places.rows[2].business_status = "PERMANENTLY_CLOSED"
    stops = [BODY["stops"][0], BODY["stops"][1] | {"placeId": "shop"}]
    _request(harness, "PUT", path, body=BODY | {"stops": stops}, status=400)
    harness.places.rows.pop(2)
    _request(harness, "PUT", path, body=BODY | {"stops": stops}, status=404)
    harness.places.rows.pop(0)
    missing = _request(harness, "GET", path)["data"]["stops"][0]
    assert missing["available"] is False and missing["name"] == "Cafe"
    _request(harness, "PUT", path, body=BODY, status=404)


def test_catalog_outage_reads_snapshots_and_rejects_writes(harness):
    saved = _create(harness)
    path = f"/{saved['id']}"
    with harness.sessions() as session:
        row = session.scalars(select(SavedItinerary)).one()
        assert set(row.stops[0]) == {"placeId", "name", "categoryId", "activity", "time"}
        assert "private-author" not in repr(row.stops) and "private-author" not in repr(saved)

    harness.unavailable.add("dinner")
    detailed = _request(harness, "GET", path)["data"]
    assert _request(harness, "GET")["data"] == [detailed]
    assert [stop["available"] for stop in detailed["stops"]] == [None, None]
    assert [stop["name"] for stop in detailed["stops"]] == ["Cafe", "Dinner"]
    _request(harness, "POST", body=BODY, status=503)
    _request(harness, "PUT", path, body=BODY, status=503)
    _request(harness, "PUT", path, owner="other", body=BODY, status=404)


def test_per_owner_limit_is_safe_with_two_concurrent_creates(harness):
    for index in range(49):
        _create(harness, title=f"Lịch {index}")
    ready = Barrier(2)

    def post():
        ready.wait(timeout=5)
        return harness.client.post(ROOT, headers={"X-User-Id": "owner"}, json=BODY)

    with ThreadPoolExecutor(max_workers=2) as pool:
        first, second = pool.submit(post), pool.submit(post)
        responses = sorted((first.result(timeout=10), second.result(timeout=10)), key=lambda reply: reply.status_code)
    assert [response.status_code for response in responses] == [201, 409]
    assert "tối đa 50" in responses[1].json()["message"]
    assert len(_request(harness, "GET")["data"]) == 50
    _request(harness, "POST", owner="other", body=BODY, status=201)
    _request(harness, "DELETE", f"/{responses[0].json()['data']['id']}")
    _create(harness, title="Sau khi xóa")


def test_migration_0009_up_and_down(engine, settings):
    config = Config(str(SERVICE_ROOT / "alembic.ini"))
    config.set_main_option("script_location", str(SERVICE_ROOT / "alembic"))
    url = settings.database_url().render_as_string(hide_password=False)
    config.set_main_option("sqlalchemy.url", url.replace("%", "%%"))
    try:
        command.downgrade(config, "0008")
        assert not inspect(engine).has_table("saved_itinerary")
    finally:
        command.upgrade(config, "head")
    assert inspect(engine).has_table("saved_itinerary")
    origin_flag = next(
        column for column in inspect(engine).get_columns("saved_itinerary") if column["name"] == "starts_near_user"
    )
    assert origin_flag["nullable"] is False
    assert origin_flag["default"] == "false"
    indexes = inspect(engine).get_indexes("saved_itinerary")
    assert any(index["name"] == "ix_saved_itinerary_owner_created" for index in indexes)
