"""Optional real Google AI Studio checks against fake app services."""

import os

import pytest

from tests.helpers import final_text, turn


@pytest.mark.live
@pytest.mark.skipif(not os.environ.get("GEMINI_API_KEY", "").strip(), reason="GEMINI_API_KEY is not set")
def test_live_gemini_tool_turn(app_client, services):
    with app_client(gemini_api_key=os.environ["GEMINI_API_KEY"]) as client:
        events = turn(client, "Dùng search_places tìm quán cà phê yên tĩnh học nhóm gần Thủ Đức.")
    searches = [call for call in services.calls if call.url.path == "/api/places"]
    assert any(call.url.params.get("areaIds") == "hcm-thu-duc" for call in searches)
    assert "/places/cafe-a" in final_text(events)
    assert events[-1][0] == "done"


@pytest.mark.live
@pytest.mark.skipif(not os.environ.get("GEMINI_API_KEY", "").strip(), reason="GEMINI_API_KEY is not set")
def test_live_gemini_asks_for_missing_itinerary_area(app_client, services):
    with app_client(gemini_api_key=os.environ["GEMINI_API_KEY"]) as client:
        events = turn(client, "Lên lịch đi chơi chiều nay: học bài, ăn tối")

    assert events[-1][0] == "done"
    assert not services.calls
    text = final_text(events)
    assert "/places/" not in text
    assert "?" in text


@pytest.mark.live
@pytest.mark.skipif(not os.environ.get("GEMINI_API_KEY", "").strip(), reason="GEMINI_API_KEY is not set")
def test_live_gemini_uses_known_area_without_activities(app_client, services):
    with app_client(gemini_api_key=os.environ["GEMINI_API_KEY"]) as client:
        events = turn(client, "Lên lịch đi chơi ở Thủ Đức chiều nay")

    assert dict(events)["itinerary"]["areaName"] == "TP. Thủ Đức"
    assert all(stop["suggested"] for stop in dict(events)["itinerary"]["stops"])
    assert any(call.url.path == "/api/areas" for call in services.calls)
    assert events[-1][0] == "done"
