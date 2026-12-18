"""Saved itinerary operations.

Bước 1: Load the caller's itinerary and collect its place IDs.
Bước 2: Fetch current catalog data and validate writes.
Bước 3: Store the stop snapshots and render the latest public place facts.
"""

from datetime import UTC, datetime
from uuid import UUID, uuid4

from app.client.recommendation_inputs import RecommendationInputUnavailableError
from app.errors import ApiError, NotFoundError, ServiceUnavailableError
from app.itineraries.catalog import CatalogPlace, ItineraryCatalog
from app.itineraries.schemas import ItineraryInput, ItineraryView, StopSnapshot, StopView
from app.itineraries.store import ItineraryStore
from app.models import SavedItinerary


class ItineraryService:
    def __init__(self, store: ItineraryStore, catalog: ItineraryCatalog) -> None:
        self._store = store
        self._catalog = catalog

    def _places(self, owner: str, ids: set[str]) -> dict[str, CatalogPlace] | None:
        try:
            return self._catalog.places(owner, ids)
        except RecommendationInputUnavailableError:
            # A partial lookup cannot distinguish a missing venue from an outage.
            return None

    @staticmethod
    def _snapshots(
        body: ItineraryInput, places: dict[str, CatalogPlace] | None, existing: list[StopSnapshot]
    ) -> list[StopSnapshot]:
        if places is None:
            raise ServiceUnavailableError("Chưa kiểm tra được địa điểm. Vui lòng thử lại.")
        previous = {stop.place_id: stop for stop in existing}
        snapshots = []
        for stop in body.stops:
            place = places.get(stop.place_id)
            if place is None:
                raise NotFoundError("Không tìm thấy một địa điểm trong lịch trình.")
            # BR-37 / BR-40: Only an existing stop may retain a venue that has since closed.
            if place.is_active():
                name, category = place.name, place.category_id
            elif stop.place_id in previous:
                snapshot = previous[stop.place_id]
                name, category = snapshot.name, snapshot.category_id
            else:
                raise ApiError(400, "Một địa điểm trong lịch trình không còn hoạt động.")
            snapshots.append(StopSnapshot(**stop.model_dump(), name=name, category_id=category))
        return snapshots

    @staticmethod
    def _view(row: SavedItinerary, places: dict[str, CatalogPlace] | None) -> ItineraryView:
        # NFR-10 / BR-09 and NFR-15: expose only public catalog facts and the user's own stop labels.
        stops = []
        for raw in row.stops:
            place = places.get(raw["placeId"]) if places is not None else None
            if place is not None and place.is_active():
                point = place.location
                stops.append(
                    StopView(
                        activity=raw["activity"],
                        time=raw["time"],
                        place_id=place.id,
                        name=place.name,
                        category_id=place.category_id,
                        available=True,
                        address=point.address if point is not None else None,
                        latitude=point.latitude if point is not None else None,
                        longitude=point.longitude if point is not None else None,
                        price_level=place.price_level,
                        rating=place.rating,
                    )
                )
            else:
                stops.append(StopView(**raw, available=None if places is None else False))
        return ItineraryView(
            id=row.id,
            title=row.title,
            area_name=row.area_name,
            starts_near_user=row.starts_near_user,
            created_at=row.created_at.astimezone(UTC),
            updated_at=row.updated_at.astimezone(UTC),
            stops=stops,
        )

    def list(self, owner: str, limit: int, offset: int) -> list[ItineraryView]:
        rows = self._store.list(owner, limit, offset)
        places = self._places(owner, {stop["placeId"] for row in rows for stop in row.stops})
        return [self._view(row, places) for row in rows]

    def get(self, owner: str, itinerary_id: UUID) -> ItineraryView:
        row = self._store.get(owner, itinerary_id)
        return self._view(row, self._places(owner, {stop["placeId"] for stop in row.stops}))

    def create(self, owner: str, body: ItineraryInput) -> ItineraryView:
        places = self._places(owner, {stop.place_id for stop in body.stops})
        stops = self._snapshots(body, places, [])
        now = datetime.now(UTC)
        row = SavedItinerary(
            id=uuid4(),
            owner_id=owner,
            title=body.title,
            area_name=body.area_name,
            starts_near_user=body.starts_near_user,
            stops=[stop.model_dump(by_alias=True) for stop in stops],
            created_at=now,
            updated_at=now,
        )
        self._store.create(row)
        return self._view(row, places)

    def replace(self, owner: str, itinerary_id: UUID, body: ItineraryInput) -> ItineraryView:
        # Check ownership before catalog I/O and again under lock against concurrent replaces or deletes.
        self._store.get(owner, itinerary_id)
        places = self._places(owner, {stop.place_id for stop in body.stops})
        with self._store.edit(owner, itinerary_id) as row:
            existing = [StopSnapshot.model_validate(raw) for raw in row.stops]
            stops = self._snapshots(body, places, existing)
            row.title = body.title
            row.area_name = body.area_name
            row.starts_near_user = body.starts_near_user
            row.stops = [stop.model_dump(by_alias=True) for stop in stops]
            row.updated_at = datetime.now(UTC)
        return self._view(row, places)

    def delete(self, owner: str, itinerary_id: UUID) -> None:
        self._store.delete(owner, itinerary_id)
