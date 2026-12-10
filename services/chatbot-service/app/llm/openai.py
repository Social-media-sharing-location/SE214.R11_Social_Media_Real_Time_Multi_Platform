"""LLM · OpenAI Adapter · translate each chat step to and from Chat Completions."""

import json
from typing import Any

import httpx

from app.llm.base import Message, ProviderError, Reply, ToolCall, ToolSpec, Usage
from app.llm.http import request_json


def _message(message: Message) -> dict[str, Any]:
    if message.tool_call is not None:
        return {"role": "tool", "content": message.text, "tool_call_id": message.tool_call.id}
    result: dict[str, Any] = {"role": message.role, "content": message.text}
    if message.calls:
        result["tool_calls"] = [
            {
                "id": call.id,
                "type": "function",
                "function": {
                    "name": call.name,
                    "arguments": call.arguments if isinstance(call.arguments, str) else json.dumps(call.arguments),
                },
            }
            for call in message.calls
        ]
    return result


class OpenAIChat:
    def __init__(self, http: httpx.AsyncClient, key: str, model: str) -> None:
        self._http = http
        self._key = key
        self._model = model

    async def chat(self, messages: list[Message], tools: list[ToolSpec]) -> Reply:
        body: dict[str, Any] = {
            "model": self._model,
            "messages": [_message(message) for message in messages],
            "max_completion_tokens": 1024,
        }
        if tools:
            body["tools"] = [
                {
                    "type": "function",
                    "function": {
                        "name": tool.name,
                        "description": tool.description,
                        "parameters": tool.parameters,
                    },
                }
                for tool in tools
            ]
        data = await request_json(
            self._http, "https://api.openai.com/v1/chat/completions", {"Authorization": f"Bearer {self._key}"}, body
        )
        try:
            message = data["choices"][0]["message"]
            calls = tuple(
                ToolCall(call["id"], call["function"]["name"], call["function"]["arguments"])
                for call in message.get("tool_calls", [])
            )
            stats = data["usage"]
            usage = Usage(stats["prompt_tokens"], stats["completion_tokens"])
            return Reply(self._model, Message("assistant", message.get("content") or "", calls), usage)
        except (AttributeError, IndexError, KeyError, TypeError, ValueError):
            raise ProviderError() from None
