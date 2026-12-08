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
@pytest.mark.parametrize(
    "message",
    [
        pytest.param("Lên lịch đi chơi chiều nay: học bài, ăn tối", id="missing-area"),
        pytest.param("Lên lịch đi chơi ở Q1 chiều nay", id="missing-activities"),
    ],
)
def test_live_gemini_asks_for_missing_itinerary_details(app_client, services, message):
    with app_client(gemini_api_key=os.environ["GEMINI_API_KEY"]) as client:
        events = turn(client, message)

    assert events[-1][0] == "done"
    assert not services.calls
    text = final_text(events)
    assert "/places/" not in text
    assert "?" in text
