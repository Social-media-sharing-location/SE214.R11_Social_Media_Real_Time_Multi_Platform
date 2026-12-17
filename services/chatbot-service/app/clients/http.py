"""Clients · app HTTP transport · forward caller identity with downstream reads."""

from collections.abc import Awaitable, Callable
from typing import Any

import httpx

from app.errors import DataUnavailableError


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
            return response.json()["data"]
        except (httpx.HTTPError, LookupError, TypeError, ValueError):
            raise DataUnavailableError() from None
