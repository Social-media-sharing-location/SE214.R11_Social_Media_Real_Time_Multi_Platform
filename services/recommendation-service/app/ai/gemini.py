"""Adapters over Google Gemini (``generateContent`` and ``embedContent``)."""

from typing import Any

import httpx

from app.ai import prompt
from app.ai.base import AiProviderError, AttributeOption
from app.ai.http import embedding_values, post_json
from app.config import Settings

BASE_URL = "https://generativelanguage.googleapis.com/v1beta"

# Gemini's JSON mode with a response schema: the reply is already shaped like our contract.
_RESPONSE_SCHEMA: dict[str, Any] = {
    "type": "OBJECT",
    "properties": {
        "aspects": {
            "type": "ARRAY",
            "items": {
                "type": "OBJECT",
                "properties": {
                    "aspect": {"type": "STRING"},
                    "attributeId": {"type": "STRING", "nullable": True},
                    "sentiment": {"type": "NUMBER"},
                    "evidence": {"type": "STRING"},
                },
                "required": ["aspect", "sentiment", "evidence"],
            },
        }
    },
    "required": ["aspects"],
}


class GeminiAspectExtractor:
    def __init__(self, client: httpx.Client, settings: Settings) -> None:
        self._client = client
        self._settings = settings

    @property
    def configured(self) -> bool:
        return bool(self._settings.gemini_api_key.strip())

    @property
    def provider(self) -> str:
        return "gemini"

    @property
    def model(self) -> str:
        return self._settings.gemini_chat_model

    def extract(self, review_content: str, category_attributes: list[AttributeOption]) -> str:
        body = {
            "systemInstruction": {"parts": [{"text": prompt.SYSTEM}]},
            "contents": [
                {
                    "role": "user",
                    "parts": [{"text": prompt.user_message(review_content, category_attributes)}],
                }
            ],
            "generationConfig": {
                "temperature": 0,
                "responseMimeType": "application/json",
                "responseSchema": _RESPONSE_SCHEMA,
            },
        }
        reply = post_json(
            self._client,
            "Gemini",
            f"{BASE_URL}/models/{self._settings.gemini_chat_model}:generateContent",
            {"x-goog-api-key": self._settings.gemini_api_key},
            body,
        )
        try:
            text = reply["candidates"][0]["content"]["parts"][0]["text"]
        except (KeyError, IndexError, TypeError) as missing:
            raise AiProviderError("Gemini returned no text candidate") from missing
        if not isinstance(text, str):
            raise AiProviderError("Gemini returned no text candidate")
        return text


class GeminiEmbeddingProvider:
    def __init__(self, client: httpx.Client, settings: Settings) -> None:
        self._client = client
        self._settings = settings

    @property
    def configured(self) -> bool:
        return bool(self._settings.gemini_api_key.strip())

    @property
    def model(self) -> str:
        return self._settings.gemini_embedding_model

    def embed(self, text: str) -> list[float]:
        # outputDimensionality keeps vectors small (storage, cosine cost); all vectors share one size.
        body = {
            "model": f"models/{self._settings.gemini_embedding_model}",
            "content": {"parts": [{"text": text}]},
            "outputDimensionality": self._settings.gemini_embedding_dimensions,
        }
        reply = post_json(
            self._client,
            "Gemini",
            f"{BASE_URL}/models/{self._settings.gemini_embedding_model}:embedContent",
            {"x-goog-api-key": self._settings.gemini_api_key},
            body,
        )
        return embedding_values(reply.get("embedding", {}).get("values") if isinstance(reply, dict) else None)
