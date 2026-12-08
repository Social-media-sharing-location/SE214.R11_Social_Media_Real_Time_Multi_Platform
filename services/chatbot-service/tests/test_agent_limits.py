"""Bound agent steps even when the provider keeps asking for tools."""

from app.llm.fake import FakeChat
from tests.helpers import final_text, tool, turn


def test_repeated_tool_choices_stop_after_four_steps(app_client, services):
    model = FakeChat([tool("search_places", {})] * 4)
    with app_client(model) as client:
        events = turn(client, "Tìm quán")
    assert len(model.requests) == len(services.calls) == 4
    assert "/places/cafe-a" in final_text(events)
    assert events[-1] == ("done", {"usage": {"promptTokens": 60, "completionTokens": 20, "totalTokens": 80}})
