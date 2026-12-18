"""Read only the public place facts needed for saved itineraries.

Bước 1: Load requested IDs in small batches from the ordinary place detail endpoint.
Bước 2: Keep closed venues visible to validation and treat HTTP 404 as missing.
Bước 3: Signal any upstream failure so the service can use its saved snapshots.
"""

from collections.abc import Callable
from concurrent.futures import ThreadPoolExecutor
from itertools import batched
from typing import Protocol
from urllib.parse import quote

import httpx
from pydantic import BaseModel, ConfigDict, Field
from pydantic.alias_generators import to_camel

from app.client.recommendation_inputs import RecommendationInputUnavailableError

_PARALLEL_READS = 8


class _PublicData(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True)


class Location(_PublicData):
    address: str | None = None
    latitude: float | None = None
    longitude: float | None = None


class CatalogPlace(_PublicData):
    id: str
    name: str
    category_id: str = Field(alias="primaryCategoryId")
    business_status: str
    record_status: str
    merged_into_place_id: str | None = None
    location: Location | None = None
    price_level: str | None = None
    rating: float | None = None

    def is_active(self) -> bool:
        # BR-37 / BR-40: mirrors the catalog rule used for recommendation candidates.
        return self.business_status == "ACTIVE" and self.record_status == "ACTIVE" and not self.merged_into_place_id


class _PlaceReply(_PublicData):
    data: CatalogPlace


class ItineraryCatalog(Protocol):
    def places(self, owner: str, ids: set[str]) -> dict[str, CatalogPlace]: ...


class PostItineraryCatalog:
    def __init__(self, http: httpx.Client, base_url: Callable[[], str]) -> None:
        self._http = http
        self._base_url = base_url

    def places(self, owner: str, ids: set[str]) -> dict[str, CatalogPlace]:
        if not ids:
            return {}
        try:
            # The paged recommendation feed omits closed venues and contains reviews. Detail supplies public facts.
            base_url = self._base_url()
            places = {}
            with ThreadPoolExecutor(max_workers=_PARALLEL_READS) as pool:
                for batch in batched(sorted(ids), _PARALLEL_READS):
                    rows = pool.map(lambda key: self._place(base_url, owner, key), batch)
                    places.update((place.id, place) for place in rows if place is not None)
            return places
        except (httpx.HTTPError, LookupError, TypeError, ValueError) as error:
            raise RecommendationInputUnavailableError(type(error).__name__) from error

    def _place(self, base_url: str, owner: str, place_id: str) -> CatalogPlace | None:
        response = self._http.get(f"{base_url}/api/places/{quote(place_id, safe='')}", headers={"X-User-Id": owner})
        if response.status_code == 404:
            return None
        response.raise_for_status()
        place = _PlaceReply.model_validate(response.json()).data
        if place.id != place_id:
            raise ValueError("Unexpected place ID in response")
        return place
