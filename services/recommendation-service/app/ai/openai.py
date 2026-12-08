"""Adapters over OpenAI (chat completions and embeddings)."""

import httpx

from app.ai import prompt
from app.ai.base import AiProviderError, AttributeOption
from app.ai.http import embedding_values, post_json
from app.config import Settings

BASE_URL = "https://api.openai.com/v1"


class OpenAiAspectExtractor:
    """Uses ``json_object`` response mode (the system prompt spells out the exact JSON shape)."""

    def __init__(self, client: httpx.Client, settings: Settings) -> None:
        self._client = client
        self._settings = settings

    @property
    def configured(self) -> bool:
        return bool(self._settings.openai_api_key.strip())

    @property
    def provider(self) -> str:
        return "openai"

    @property
    def model(self) -> str:
        return self._settings.openai_chat_model

    def extract(self, review_content: str, category_attributes: list[AttributeOption]) -> str:
        body = {
            "model": self._settings.openai_chat_model,
            "temperature": 0,
            "response_format": {"type": "json_object"},
            "messages": [
                {"role": "system", "content": prompt.SYSTEM},
                {"role": "user", "content": prompt.user_message(review_content, category_attributes)},
            ],
        }
        reply = post_json(
            self._client,
            "OpenAI",
            f"{BASE_URL}/chat/completions",
            {"Authorization": f"Bearer {self._settings.openai_api_key}"},
            body,
        )
        try:
            text = reply["choices"][0]["message"]["content"]
        except (KeyError, IndexError, TypeError) as missing:
            raise AiProviderError("OpenAI returned no message content") from missing
        if not isinstance(text, str):
            raise AiProviderError("OpenAI returned no message content")
        return text


class OpenAiEmbeddingProvider:
    def __init__(self, client: httpx.Client, settings: Settings) -> None:
        self._client = client
        self._settings = settings

    @property
    def configured(self) -> bool:
        return bool(self._settings.openai_api_key.strip())

    @property
    def model(self) -> str:
        return self._settings.openai_embedding_model

    def embed(self, text: str) -> list[float]:
        reply = post_json(
            self._client,
            "OpenAI",
            f"{BASE_URL}/embeddings",
            {"Authorization": f"Bearer {self._settings.openai_api_key}"},
            {"model": self._settings.openai_embedding_model, "input": text},
        )
        try:
            values = reply["data"][0]["embedding"]
        except (KeyError, IndexError, TypeError) as missing:
            raise AiProviderError("Embedding reply had no vector") from missing
        return embedding_values(values)
