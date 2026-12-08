"""Chat · SSE encoding · serialize progress, validated answers and terminal frames."""

import json
from collections.abc import Iterator
from typing import Any, Literal

from app.llm.base import Usage

EventName = Literal["status", "places", "comparison", "itinerary", "delta", "done", "error"]


def encode_event(name: EventName, data: dict[str, Any]) -> str:
    return f"event: {name}\ndata: {json.dumps(data, ensure_ascii=False)}\n\n"


def answer_events(answer: str, usage: Usage) -> Iterator[str]:
    # The browser joins the validated chunks verbatim, so keep whitespace at each boundary.
    for start in range(0, len(answer), 80):
        yield encode_event("delta", {"text": answer[start : start + 80]})
    yield encode_event(
        "done",
        {
            "usage": {
                "promptTokens": usage.prompt_tokens,
                "completionTokens": usage.completion_tokens,
                "totalTokens": usage.total,
            }
        },
    )
