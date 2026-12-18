"""Clients · app HTTP transport · forward caller identity with downstream reads."""

from collections.abc import Awaitable, Callable, Iterator
from contextlib import contextmanager
from contextvars import ContextVar
from typing import Any

import httpx

from app.errors import DataUnavailableError

# Keep response metadata local to one tool invocation, including when tools run concurrently.
_ranking: ContextVar[dict[str, Any] | None] = ContextVar("ranking", default=None)


@contextmanager
def capture_ranking() -> Iterator[dict[str, Any]]:
    metadata: dict[str, Any] = {}
    token = _ranking.set(metadata)
    try:
        yield metadata
    finally:
        _ranking.reset(token)


class ServiceReader:
    def __init__(
        self,
        http: httpx.AsyncClient,
        base_url: Callable[[], Awaitable[str]],
        timeout: httpx.Timeout | None = None,
    ) -> None:
        """``timeout`` overrides the shared client's default for one slower downstream service."""
        self._http = http
        self._base_url = base_url
        self._timeout = timeout

    async def get(self, path: str, caller: str, **params: Any) -> Any:
        extra = {"timeout": self._timeout} if self._timeout is not None else {}
        try:
            response = await self._http.get(
                f"{await self._base_url()}{path}", params=params, headers={"X-User-Id": caller}, **extra
            )
            if response.status_code == 404:
                return None
            response.raise_for_status()
            data = response.json()["data"]
            target = _ranking.get()
            if target is not None and path == "/api/recommendations" and isinstance(data, dict):
                request_id, version = data.get("requestId"), data.get("modelVersion")
                if isinstance(request_id, str) and isinstance(version, str):
                    target.update(requestId=request_id, modelVersion=version)
            return data
        except (httpx.HTTPError, LookupError, TypeError, ValueError):
            raise DataUnavailableError() from None
