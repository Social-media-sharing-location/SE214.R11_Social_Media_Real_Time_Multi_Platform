"""Create scripted model replies and decode SSE data for acceptance assertions."""

import asyncio
import json
from typing import Any

from fastapi.testclient import TestClient

from app.agent.prompts import SYSTEM_PROMPT
from app.llm.base import Message, Reply, ToolCall, Usage
from app.safety.output_filters import Output, output_chain
from app.tools.base import PlaceFacts, ToolResult


def tool(name: str, args: Any) -> Reply:
    return Reply("fake-v1", Message("assistant", calls=(ToolCall(name, name, args),)), Usage(15, 5))


def answer(text: str) -> Reply:
    return Reply("fake-v1", Message("assistant", text), Usage(25, 10))


def turn(
    client: TestClient, message: str, caller: str = "viewer", history: list[Any] | None = None
) -> list[tuple[str, Any]]:
    response = client.post(
        "/api/chatbot/messages", json={"message": message, "history": history or []}, headers={"X-User-Id": caller}
    )
    assert response.status_code == 200
    assert response.headers["content-type"].startswith("text/event-stream")
    assert response.headers["x-accel-buffering"] == "no"
    return [
        (event.removeprefix("event: "), json.loads(data.removeprefix("data: ")))
        for frame in response.text.strip().split("\n\n")
        for event, data in [frame.split("\n", 1)]
    ]


def final_text(events: list[tuple[str, Any]]) -> str:
    return "".join(payload["text"] for event, payload in events if event == "delta")


def place_facts(place_id: str = "cafe-a", name: str = "Mây", rating: float = 4.3, review_count: int = 12, **fields):
    """A visible place as the tools return it. Defaults match the conftest catalogue."""
    return PlaceFacts(place_id=place_id, name=name, rating=rating, review_count=review_count, **fields)


def filter_answer(question: str, text: str, places=None, reviews=None) -> str:
    """Run text through the same output chain that main.py wires, with one tool result holding these places."""
    places = [place_facts()] if places is None else places
    output = Output(question, text, [ToolResult(places=places, reviews=reviews or [])])
    asyncio.run(output_chain(SYSTEM_PROMPT).run(output))
    return output.answer
