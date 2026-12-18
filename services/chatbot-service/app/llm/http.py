"""LLM · provider HTTP transport · turn remote failures into safe retry metadata."""

from datetime import UTC, datetime
from email.utils import parsedate_to_datetime
from typing import Any

import httpx

from app.llm.base import ProviderError


def _retry_after(value: str) -> float | None:
    """Read a delay in seconds or an HTTP date, as specified by Retry-After."""
    value = value.strip()
    try:
        if value.isascii() and value.isdecimal():
            return int(value)
        when = parsedate_to_datetime(value)
        if when.tzinfo is None:
            when = when.replace(tzinfo=UTC)
        return max(0.0, (when - datetime.now(UTC)).total_seconds())
    except (ValueError, OverflowError):
        return None


async def request_json(
    http: httpx.AsyncClient, url: str, headers: dict[str, str], body: dict[str, Any]
) -> dict[str, Any]:
    try:
        response = await http.post(url, headers=headers, json=body)
    except httpx.TimeoutException:
        raise ProviderError(transient=True, timed_out=True) from None
    except httpx.TransportError:
        raise ProviderError(transient=True) from None

    status = response.status_code
    if not response.is_success:
        transient = status in {408, 429} or 500 <= status < 600
        retry_after = response.headers.get("Retry-After")
        raise ProviderError(
            transient=transient,
            status_code=status,
            retry_after=_retry_after(retry_after) if transient and retry_after is not None else None,
            timed_out=status in {408, 504},
        )

    try:
        data = response.json()
    except ValueError:
        raise ProviderError(status_code=status) from None
    if not isinstance(data, dict):
        raise ProviderError(status_code=status)
    return data
