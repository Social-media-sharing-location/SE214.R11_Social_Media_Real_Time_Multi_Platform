"""LLM · Gemini Adapter · translate each chat step to and from generateContent."""

import json
from itertools import groupby
from typing import Any
from urllib.parse import quote
from uuid import uuid4

import httpx

from app.llm.base import Message, ProviderError, Reply, ToolCall, ToolSpec, Usage
from app.llm.http import request_json


def _tool_part(message: Message) -> dict[str, Any]:
    call = message.tool_call
    assert call is not None
    response = {"name": call.name, "response": json.loads(message.text)}
    if call.provider_id:
        response["id"] = call.provider_id
    return {"functionResponse": response}


def _contents(messages: list[Message]) -> list[dict[str, Any]]:
    contents = []
    for role, group in groupby(messages, key=lambda message: message.role):
        if role == "system":
            continue
        if role == "tool":
            # Gemini expects parallel function responses together and in call order.
            contents.append({"role": "user", "parts": [_tool_part(message) for message in group]})
            continue
        for message in group:
            contents.append(
                {
                    "role": "model" if role == "assistant" else "user",
                    "parts": list(message.gemini_parts) or [{"text": message.text}],
                }
            )
    return contents


class GeminiChat:
    def __init__(self, http: httpx.AsyncClient, key: str, model: str) -> None:
        self._http = http
        self._key = key
        self._model = model

    async def chat(self, messages: list[Message], tools: list[ToolSpec]) -> Reply:
        body: dict[str, Any] = {
            "systemInstruction": {"parts": [{"text": messages[0].text}]},
            "contents": _contents(messages),
            "generationConfig": {"maxOutputTokens": 1024},
        }
        if tools:
            body["tools"] = [
                {
                    "functionDeclarations": [
                        {"name": tool.name, "description": tool.description, "parametersJsonSchema": tool.parameters}
                        for tool in tools
                    ]
                }
            ]
        model = quote(self._model, safe="")
        data = await request_json(
            self._http,
            f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent",
            {"x-goog-api-key": self._key},
            body,
        )
        try:
            if (data.get("promptFeedback") or {}).get("blockReason"):
                raise ProviderError("Gemini blocked the prompt")
            if not (candidates := data.get("candidates")):
                raise ProviderError("Gemini returned no candidates")
            candidate = candidates[0]
            if candidate.get("finishReason") not in (None, "", "FINISH_REASON_UNSPECIFIED", "STOP", "MAX_TOKENS"):
                raise ProviderError("Gemini did not return usable content")
            parts = tuple((candidate.get("content") or {}).get("parts", ()))
            calls = tuple(
                ToolCall(str(call.get("id") or uuid4()), call["name"], call.get("args", {}), call.get("id"))
                for part in parts
                if (call := part.get("functionCall")) is not None
            )
            text = "".join(part.get("text", "") for part in parts if not part.get("thought"))
            if not calls and not text.strip():
                raise ProviderError("Gemini did not return usable content")
            stats = data["usageMetadata"]
            prompt_tokens = stats["promptTokenCount"]
            completion_tokens = stats.get("candidatesTokenCount", 0) + stats.get("thoughtsTokenCount", 0)
            usage = Usage(
                prompt_tokens, stats.get("totalTokenCount", prompt_tokens + completion_tokens) - prompt_tokens
            )
        except (AttributeError, IndexError, KeyError, TypeError, ValueError):
            raise ProviderError() from None
        # Preserve signed parts verbatim so Gemini can validate tool follow-ups.
        return Reply(self._model, Message("assistant", text, calls, gemini_parts=parts), usage)
