import asyncio

import httpx
import pytest

from app.clients.http import ServiceReader
from app.errors import DataUnavailableError
from app.llm.fake import FakeChat
from tests.helpers import answer, final_text, tool, turn


async def _base() -> str:
    return "http://downstream"


def _read_timeout(reader_timeout: httpx.Timeout | None) -> float | None:
    """Send one read through a client whose default is 5 s and return the read timeout the request carried."""
    seen: dict[str, float | None] = {}

    def handle(request: httpx.Request) -> httpx.Response:
        seen["read"] = request.extensions["timeout"]["read"]
        return httpx.Response(200, json={"data": {"items": []}})

    async def run() -> None:
        client = httpx.AsyncClient(timeout=httpx.Timeout(5, connect=3), transport=httpx.MockTransport(handle))
        async with client as http:
            await ServiceReader(http, _base, reader_timeout).get("/api/recommendations", "caller")

    asyncio.run(run())
    return seen["read"]


def test_reader_keeps_the_shared_client_timeout_by_default() -> None:
    assert _read_timeout(None) == 5


def test_recommendation_reader_waits_longer_than_the_recommendation_ai_budget() -> None:
    # recommendation-service may spend 15 s on AI analysis on a first visit; 20 s covers it plus ranking.
    assert _read_timeout(httpx.Timeout(20, connect=3)) == 20


def test_reader_timeout_still_maps_to_data_unavailable() -> None:
    def handle(request: httpx.Request) -> httpx.Response:
        raise httpx.ReadTimeout("slow", request=request)

    async def run() -> None:
        async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as http:
            await ServiceReader(http, _base, httpx.Timeout(20, connect=3)).get("/api/recommendations", "caller")

    with pytest.raises(DataUnavailableError):
        asyncio.run(run())


def test_app_gives_recommendation_reads_the_longer_timeout(app_client, services) -> None:
    seen: dict[str, float] = {}
    original = services.handle

    def recording(request: httpx.Request) -> httpx.Response:
        seen[request.url.host] = request.extensions["timeout"]["read"]
        return original(request)

    services.handle = recording
    model = FakeChat([tool("my_recommendations", {}), answer("Đây là gợi ý cho bạn.")])
    with app_client(model) as client:
        final_text(turn(client, "Gợi ý quán hợp gu"))
    assert seen["recommendations.invalid"] == 20
