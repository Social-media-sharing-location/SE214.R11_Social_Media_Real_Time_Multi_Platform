import json

import httpx

from app.llm.fake import FakeChat
from tests.helpers import answer, tool, turn


def test_feedback_stays_in_ui_event_at_original_position(app_client, services, monkeypatch):
    request_id = "72e51c55-00aa-44b0-ace6-60b419bb94ee"
    items = [
        {"placeId": "a", "categoryId": "fashion-store", "name": "Shop", "rating": 4, "reviewCount": 2},
        {"placeId": "b", "categoryId": "cafe", "name": "Coffee", "rating": 4, "reviewCount": 3},
    ]
    data = {"requestId": request_id, "modelVersion": "ltr-demo", "items": items}
    monkeypatch.setattr(services, "handle", lambda _: httpx.Response(200, json={"data": data}))
    model = FakeChat([tool("my_recommendations", {"categoryId": "cafe"}), answer("[Coffee](/places/b)")])
    with app_client(model) as client:
        events = turn(client, "Gợi ý quán cà phê hợp gu mình")
    payload = next(data for event, data in events if event == "places")
    assert payload["feedback"] == {"b": {"position": 2, "requestId": request_id, "modelVersion": "ltr-demo"}}
    assert request_id not in json.dumps(model.requests[-1], default=str)
