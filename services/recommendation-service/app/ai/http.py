"""Helpers shared by the vendor adapters."""

from typing import Any

import httpx

from app.ai.base import AiProviderError
from app.config import Settings


def make_client(settings: Settings) -> httpx.Client:
    """The HTTP client the adapters share. Timeouts guarantee a stuck vendor cannot hang a request."""
    timeout = httpx.Timeout(settings.ai_read_timeout, connect=settings.ai_connect_timeout)
    return httpx.Client(timeout=timeout)


def post_json(client: httpx.Client, vendor: str, url: str, headers: dict[str, str], body: dict[str, Any]) -> Any:
    """POST and return the parsed JSON; any transport/HTTP failure becomes an ``AiProviderError`` without payload."""
    try:
        response = client.post(url, headers=headers, json=body)
        response.raise_for_status()
        return response.json()
    except (httpx.HTTPError, ValueError) as failure:
        raise AiProviderError(f"{vendor} request failed: {type(failure).__name__}") from failure


def embedding_values(values: Any) -> list[float]:
    """Reads the numeric array both vendors return for an embedding."""
    if not isinstance(values, list) or not values:
        raise AiProviderError("Embedding reply had no vector")
    return [float(value) for value in values]
