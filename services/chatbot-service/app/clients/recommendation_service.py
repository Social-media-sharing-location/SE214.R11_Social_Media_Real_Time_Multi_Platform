"""Clients · recommendation adapter · read caller recommendations and aggregate aspects."""

from typing import Literal

from pydantic import BaseModel, Field

from app.clients.http import ServiceReader
from app.clients.models import Count, Place, ServiceData, parse

Intent = Literal["study", "date", "quick", "chill"]


class Aspect(ServiceData):
    label: str = Field(max_length=255)
    praise_count: Count
    complaint_count: Count


class _Recommendations(BaseModel):
    items: list[Place]


class _Aspects(BaseModel):
    aspects: list[Aspect]


class RecommendationService:
    def __init__(self, reader: ServiceReader) -> None:
        self._reader = reader

    async def recommendations(self, caller: str, intent: Intent | None) -> list[Place]:
        params = {"intent": intent} if intent else {}
        data = await self._reader.get("/api/recommendations", caller, limit=6, **params)
        return parse(_Recommendations, data).items[:6]

    async def aspects(self, caller: str, place_id: str) -> list[Aspect]:
        data = await self._reader.get(f"/internal/recommendations/places/{place_id}/aspects", caller)
        return parse(_Aspects, data).aspects[:8] if data is not None else []
